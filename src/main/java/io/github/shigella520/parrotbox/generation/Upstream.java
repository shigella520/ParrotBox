package io.github.shigella520.parrotbox.generation;

import io.github.shigella520.parrotbox.settings.Text;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Shared HTTP helpers for provider calls. */
final class Upstream {
    private static final int MAX_ERROR_SNIPPET = 300;

    private Upstream() {
    }

    static URI endpoint(String baseUrl, String path) throws UpstreamException {
        String base = Text.stripTrailingSlashes(baseUrl);
        if (base.isEmpty()) {
            throw new UpstreamException("Provider base URL is not configured.");
        }
        URI uri;
        try {
            uri = URI.create(base + (path.startsWith("/") ? path : "/" + path));
        } catch (IllegalArgumentException exception) {
            throw new UpstreamException("Provider base URL is invalid.");
        }
        if (!"http".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(uri.getScheme())) {
            throw new UpstreamException("Provider base URL must use http or https.");
        }
        return uri;
    }

    /**
     * Sends with a hard total deadline: the request timeout alone does not bound slow response bodies.
     */
    static HttpResponse<byte[]> send(HttpClient client, HttpRequest request, int timeoutSeconds)
            throws UpstreamException, InterruptedException {
        CompletableFuture<HttpResponse<byte[]>> future = client.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray());
        try {
            return future.get(Math.max(1, timeoutSeconds), TimeUnit.SECONDS);
        } catch (TimeoutException exception) {
            future.cancel(true);
            throw new UpstreamException("Provider timed out after " + timeoutSeconds + " s.");
        } catch (ExecutionException exception) {
            Throwable cause = exception.getCause() == null ? exception : exception.getCause();
            if (cause instanceof HttpTimeoutException) {
                throw new UpstreamException("Provider timed out after " + timeoutSeconds + " s.");
            }
            throw new UpstreamException("Provider request failed: " + cause.getClass().getSimpleName(), cause);
        } catch (InterruptedException exception) {
            future.cancel(true);
            throw exception;
        }
    }

    static Duration timeout(int seconds) {
        return Duration.ofSeconds(Math.max(1, seconds));
    }

    static UpstreamException httpError(String provider, HttpResponse<byte[]> response) {
        return new UpstreamException(provider + " returned HTTP " + response.statusCode() + ": " + snippet(response.body()));
    }

    static String snippet(byte[] body) {
        if (body == null || body.length == 0) {
            return "(empty body)";
        }
        String text = new String(body, StandardCharsets.UTF_8).replaceAll("\\s+", " ").strip();
        return Text.truncate(text, MAX_ERROR_SNIPPET);
    }

    static String requestId(HttpHeaders headers) {
        return headers.firstValue("x-request-id")
                .or(() -> headers.firstValue("request-id"))
                .or(() -> headers.firstValue("openai-request-id"))
                .or(() -> headers.firstValue("cf-ray"))
                .orElse("n/a");
    }
}
