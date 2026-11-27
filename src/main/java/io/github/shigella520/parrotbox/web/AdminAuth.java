package io.github.shigella520.parrotbox.web;

import io.github.shigella520.parrotbox.config.ParrotBoxProperties;
import io.github.shigella520.parrotbox.settings.Text;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Password login for the admin UI with in-memory sessions and per-client login throttling. */
@Component
public class AdminAuth {
    public static final String COOKIE = "PARROTBOX_ADMIN";
    private static final Logger log = LoggerFactory.getLogger(AdminAuth.class);
    private static final Duration SESSION_TTL = Duration.ofHours(12);
    private static final int MAX_FAILURES = 5;
    private static final Duration LOCK = Duration.ofMinutes(10);

    private final ParrotBoxProperties properties;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Long> sessions = new ConcurrentHashMap<>();
    private final Map<String, Failures> failures = new ConcurrentHashMap<>();

    public AdminAuth(ParrotBoxProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    public boolean enabled() {
        return !Text.isBlank(properties.getAdminPassword());
    }

    /** Returns the Set-Cookie header value for a new session. */
    public String login(String password, HttpServletRequest request) {
        if (!enabled()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Admin UI is disabled (ADMIN_PASSWORD is not set).");
        }
        String client = clientKey(request);
        long now = clock.millis();
        Failures record = failures.get(client);
        if (record != null && record.lockedUntil > now) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many failed attempts. Try again later.");
        }
        byte[] expected = properties.getAdminPassword().getBytes(StandardCharsets.UTF_8);
        byte[] actual = (password == null ? "" : password).getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(expected, actual)) {
            Failures next = record == null || record.lockedUntil != 0 ? new Failures() : record;
            next.count++;
            if (next.count >= MAX_FAILURES) {
                next.lockedUntil = now + LOCK.toMillis();
            }
            failures.put(client, next);
            log.warn("admin_login_failed client={}", client);
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Wrong password.");
        }
        failures.remove(client);
        sessions.entrySet().removeIf(entry -> entry.getValue() <= now);
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        sessions.put(token, now + SESSION_TTL.toMillis());
        return cookie(token, SESSION_TTL).toString();
    }

    public String logout(HttpServletRequest request) {
        token(request).ifPresent(sessions::remove);
        return cookie("", Duration.ZERO).toString();
    }

    public boolean authenticated(HttpServletRequest request) {
        Optional<String> token = token(request);
        if (token.isEmpty()) {
            return false;
        }
        Long expires = sessions.get(token.get());
        if (expires == null) {
            return false;
        }
        if (expires <= clock.millis()) {
            sessions.remove(token.get());
            return false;
        }
        return true;
    }

    public void require(HttpServletRequest request) {
        if (!authenticated(request)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Admin login is required.");
        }
    }

    private ResponseCookie cookie(String value, Duration maxAge) {
        return ResponseCookie.from(COOKIE, value)
                .httpOnly(true)
                .secure(properties.secureCookie())
                .sameSite("Strict")
                .path("/")
                .maxAge(maxAge)
                .build();
    }

    private static Optional<String> token(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return Optional.empty();
        }
        for (Cookie cookie : cookies) {
            if (COOKIE.equals(cookie.getName()) && !Text.isBlank(cookie.getValue())) {
                return Optional.of(cookie.getValue());
            }
        }
        return Optional.empty();
    }

    /** Forwarding headers are trusted only from private-network peers (the reverse proxy chain). */
    static String clientKey(HttpServletRequest request) {
        String remote = Text.orDefault(request.getRemoteAddr(), "unknown");
        if (!privateAddress(remote)) {
            return remote;
        }
        String realIp = request.getHeader("X-Real-IP");
        if (!Text.isBlank(realIp)) {
            return realIp.strip();
        }
        String forwarded = request.getHeader("X-Forwarded-For");
        if (!Text.isBlank(forwarded)) {
            return forwarded.split(",")[0].strip();
        }
        return remote;
    }

    private static boolean privateAddress(String address) {
        if (!address.matches("[0-9.]+|[0-9A-Fa-f:]+")) {
            return false;
        }
        try {
            InetAddress parsed = InetAddress.getByName(address);
            return parsed.isLoopbackAddress() || parsed.isSiteLocalAddress() || parsed.isLinkLocalAddress();
        } catch (UnknownHostException exception) {
            return false;
        }
    }

    private static final class Failures {
        int count;
        long lockedUntil;
    }
}
