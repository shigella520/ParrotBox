package io.github.shigella520.parrotbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;

/** Small HTTP helper for integration tests against the running app. */
final class TestClient {
    static final ObjectMapper MAPPER = new ObjectMapper();
    private final String base;
    private final HttpClient http;
    private String bearer;

    TestClient(int port) {
        this.base = "http://127.0.0.1:" + port;
        this.http = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
    }

    TestClient withKey(String key) {
        TestClient client = new TestClient(Integer.parseInt(base.substring(base.lastIndexOf(':') + 1)));
        client.bearer = key;
        return client;
    }

    /** Maps a public URL (BASE_URL host) to the local test server. */
    String local(String publicUrl) {
        return publicUrl.replace(ParrotBoxFlowTest.PUBLIC_BASE, base);
    }

    Response get(String path) throws IOException, InterruptedException {
        return send(builder(path).GET());
    }

    Response get(String path, Map<String, String> headers) throws IOException, InterruptedException {
        HttpRequest.Builder builder = builder(path).GET();
        headers.forEach(builder::header);
        return send(builder);
    }

    Response post(String path, Object body) throws IOException, InterruptedException {
        return send(builder(path).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body instanceof String text ? text : MAPPER.writeValueAsString(body))));
    }

    Response put(String path, Object body) throws IOException, InterruptedException {
        return send(builder(path).header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(body))));
    }

    Response delete(String path) throws IOException, InterruptedException {
        return send(builder(path).DELETE());
    }

    private HttpRequest.Builder builder(String path) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(path.startsWith("http") ? path : base + path));
        if (bearer != null) {
            builder.header("Authorization", "Bearer " + bearer);
        }
        return builder;
    }

    private Response send(HttpRequest.Builder builder) throws IOException, InterruptedException {
        HttpResponse<byte[]> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
        return new Response(response);
    }

    record Response(HttpResponse<byte[]> raw) {
        int status() {
            return raw.statusCode();
        }

        String text() {
            return new String(raw.body(), java.nio.charset.StandardCharsets.UTF_8);
        }

        byte[] bytes() {
            return raw.body();
        }

        JsonNode json() throws IOException {
            return MAPPER.readTree(raw.body());
        }

        String header(String name) {
            return raw.headers().firstValue(name).orElse(null);
        }
    }
}
