package io.github.shigella520.parrotbox.page;

import io.github.shigella520.parrotbox.NotFoundException;
import io.github.shigella520.parrotbox.generation.AssetStorage;
import io.github.shigella520.parrotbox.generation.GenerationService;
import io.github.shigella520.parrotbox.settings.SettingsService;
import io.github.shigella520.parrotbox.settings.Text;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Page lifecycle. A {@code scope} of null means the admin (sees every page); otherwise only pages created by
 * that client are visible, and others are reported as not found.
 */
@Service
public class PageService {
    public static final int MAX_TITLE = 200;
    public static final int MAX_SUBTITLE = 400;
    public static final int MAX_MARKDOWN = 100_000;
    public static final int MAX_SOURCE_NAME = 100;
    public static final int MAX_SOURCE_URL = 2_000;
    public static final int MAX_IMAGE_STYLE = 500;
    public static final int MAX_WAIT_SECONDS = 170;
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{16,64}");

    private final PageRepository pages;
    private final GenerationService generation;
    private final SettingsService settings;
    private final AssetStorage storage;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public PageService(PageRepository pages, GenerationService generation, SettingsService settings,
                       AssetStorage storage, Clock clock) {
        this.pages = pages;
        this.generation = generation;
        this.settings = settings;
        this.storage = storage;
        this.clock = clock;
    }

    public PageRecord create(CreatePageRequest request, Long clientId) {
        if (request == null) {
            throw new IllegalArgumentException("Request body is required.");
        }
        String title = required(request.title(), "title", MAX_TITLE);
        String markdown = required(request.markdown(), "markdown", MAX_MARKDOWN);
        String subtitle = optional(request.subtitle(), "subtitle", MAX_SUBTITLE);
        String sourceName = optional(request.sourceName(), "source_name", MAX_SOURCE_NAME);
        String sourceUrl = httpUrl(optional(request.sourceUrl(), "source_url", MAX_SOURCE_URL));
        String imageStyle = optional(request.imageStyle(), "image_style", MAX_IMAGE_STYLE);
        long now = clock.millis();
        Long expiresAt = expiry(request.expiresInDays(), now);

        boolean wantCover = request.cover() == null || request.cover();
        boolean wantAudio = request.narration() == null || request.narration();
        String coverProblem = wantCover ? settings.image().readinessProblem() : "Not requested.";
        String audioProblem = wantAudio ? settings.audio().readinessProblem() : "Not requested.";

        String token = newToken();
        long id = pages.insert(new PageRepository.NewPage(token, clientId, title, subtitle, markdown, sourceName,
                sourceUrl, imageStyle, expiresAt, coverProblem, audioProblem), now);
        PageRecord page = pages.findById(id).orElseThrow();
        if (coverProblem == null) {
            generation.startCover(page);
        }
        if (audioProblem == null) {
            generation.startAudio(page);
        }
        return pages.findById(id).orElseThrow();
    }

    public PageRecord get(String token, Long scope) {
        if (token == null || !TOKEN.matcher(token).matches()) {
            throw new NotFoundException("Page was not found.");
        }
        PageRecord page = pages.findByToken(token).orElseThrow(() -> new NotFoundException("Page was not found."));
        if (scope != null && !scope.equals(page.clientId())) {
            throw new NotFoundException("Page was not found.");
        }
        return page;
    }

    /** Accepts a page id (token) or a full share URL. */
    public static String tokenFrom(String idOrUrl) {
        String value = Text.strip(idOrUrl);
        int marker = value.indexOf("/p/");
        if (marker >= 0) {
            value = value.substring(marker + 3);
            int end = value.indexOf('/');
            if (end >= 0) {
                value = value.substring(0, end);
            }
            int query = value.indexOf('?');
            if (query >= 0) {
                value = value.substring(0, query);
            }
        }
        return value;
    }

    /** Waits up to the given seconds for running cover/narration jobs to finish. */
    public PageRecord awaitSettled(String token, Long scope, Integer waitSeconds) throws InterruptedException {
        PageRecord page = get(token, scope);
        int seconds = waitSeconds == null ? 0 : Math.max(0, Math.min(MAX_WAIT_SECONDS, waitSeconds));
        long deadline = System.nanoTime() + Duration.ofSeconds(seconds).toNanos();
        while (page.generating() && System.nanoTime() < deadline) {
            Thread.sleep(Math.min(1000, Math.max(1, (deadline - System.nanoTime()) / 1_000_000)));
            page = get(token, scope);
        }
        return page;
    }

    public List<PageRecord> list(Long scope, String lifecycle, String search, int limit, int offset) {
        return pages.list(query(scope, lifecycle, search, limit, offset));
    }

    public long count(Long scope, String lifecycle, String search) {
        return pages.count(query(scope, lifecycle, search, 1, 0));
    }

    private PageRepository.PageQuery query(Long scope, String lifecycle, String search, int limit, int offset) {
        String status = Text.optional(lifecycle);
        if (status != null) {
            status = status.toLowerCase(Locale.ROOT);
            if (!List.of("active", "revoked", "expired").contains(status)) {
                throw new IllegalArgumentException("status must be active, revoked or expired.");
            }
        }
        return new PageRepository.PageQuery(scope, status, Text.optional(search),
                Math.max(1, Math.min(100, limit)), Math.max(0, offset), clock.millis());
    }

    /** Revoked pages stop being served immediately; files are kept so an admin can restore them. */
    public PageRecord revoke(String token, Long scope) {
        PageRecord page = get(token, scope);
        if (!page.revoked()) {
            pages.setStatus(page.id(), PageRecord.REVOKED, clock.millis(), clock.millis());
        }
        return pages.findById(page.id()).orElseThrow();
    }

    public PageRecord restore(String token) {
        PageRecord page = get(token, null);
        pages.setStatus(page.id(), PageRecord.ACTIVE, null, clock.millis());
        return pages.findById(page.id()).orElseThrow();
    }

    /** Removes the page and its files permanently. */
    public void delete(String token, Long scope) {
        PageRecord page = get(token, scope);
        pages.delete(page.id());
        storage.deleteAll(page.token());
    }

    public PageRecord setExpiry(String token, Integer days) {
        PageRecord page = get(token, null);
        Long expiresAt = days == null || days == 0 ? null : expiry(days, clock.millis());
        pages.setExpiresAt(page.id(), expiresAt, clock.millis());
        return pages.findById(page.id()).orElseThrow();
    }

    /**
     * Starts new cover and/or narration jobs. The current files keep being served until the new ones succeed.
     */
    public PageRecord regenerate(String token, Long scope, boolean cover, boolean narration) {
        if (!cover && !narration) {
            throw new IllegalArgumentException("Choose cover, narration, or both.");
        }
        PageRecord page = get(token, scope);
        if (page.revoked()) {
            throw new IllegalStateException("Revoked pages cannot be regenerated.");
        }
        if (cover) {
            String problem = settings.image().readinessProblem();
            if (problem != null) {
                throw new IllegalStateException(problem);
            }
        }
        if (narration) {
            String problem = settings.audio().readinessProblem();
            if (problem != null) {
                throw new IllegalStateException(problem);
            }
        }
        if (cover) {
            generation.startCover(page);
        }
        if (narration) {
            generation.startAudio(page);
        }
        return pages.findById(page.id()).orElseThrow();
    }

    public void recordView(PageRecord page) {
        pages.incrementViews(page.id());
    }

    private Long expiry(Integer days, long now) {
        int value = days == null ? settings.general().defaultExpireDays() : days;
        if (value < 0 || value > 3650) {
            throw new IllegalArgumentException("expires_in_days must be between 0 and 3650 (0 means never).");
        }
        return value == 0 ? null : now + Duration.ofDays(value).toMillis();
    }

    private String newToken() {
        byte[] bytes = new byte[16];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String required(String value, String field, int max) {
        String stripped = Text.strip(value);
        if (stripped.isEmpty()) {
            throw new IllegalArgumentException(field + " is required.");
        }
        if (stripped.length() > max) {
            throw new IllegalArgumentException(field + " must be at most " + max + " characters.");
        }
        return stripped;
    }

    private static String optional(String value, String field, int max) {
        String stripped = Text.optional(value);
        if (stripped != null && stripped.length() > max) {
            throw new IllegalArgumentException(field + " must be at most " + max + " characters.");
        }
        return stripped;
    }

    private static String httpUrl(String value) {
        if (value == null) {
            return null;
        }
        try {
            URI uri = URI.create(value);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if ((scheme.equals("http") || scheme.equals("https")) && !Text.isBlank(uri.getHost())) {
                return value;
            }
        } catch (IllegalArgumentException ignored) {
            // Reported below.
        }
        throw new IllegalArgumentException("source_url must be an http or https URL.");
    }

    public record CreatePageRequest(
            String title,
            String markdown,
            String subtitle,
            String sourceName,
            String sourceUrl,
            String imageStyle,
            Boolean cover,
            Boolean narration,
            Integer expiresInDays
    ) {
    }
}
