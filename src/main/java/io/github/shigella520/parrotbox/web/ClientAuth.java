package io.github.shigella520.parrotbox.web;

import io.github.shigella520.parrotbox.client.ApiClientService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

/** Resolves the calling client from {@code Authorization: Bearer <key>} (or {@code X-Api-Key}). */
@Component
public class ClientAuth {
    private final ApiClientService clients;

    public ClientAuth(ApiClientService clients) {
        this.clients = clients;
    }

    public Optional<ApiClientService.ApiClient> resolve(HttpServletRequest request) {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        String key = null;
        if (header != null && header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            key = header.substring(7).strip();
        } else if (request.getHeader("X-Api-Key") != null) {
            key = request.getHeader("X-Api-Key").strip();
        }
        return key == null ? Optional.empty() : clients.authenticate(key);
    }

    public ApiClientService.ApiClient require(HttpServletRequest request) {
        return resolve(request).orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                "A valid API key is required (Authorization: Bearer <key>)."));
    }
}
