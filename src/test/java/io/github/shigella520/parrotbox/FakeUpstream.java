package io.github.shigella520.parrotbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Synthetic image and TTS provider for tests. Never touches real services. */
final class FakeUpstream implements AutoCloseable {
    static final byte[] MP3 = {'I', 'D', '3', 4, 0, 0, 0, 0, 0, 0, 1, 2, 3, 4, 5, 6};
    static final byte[] WAV = {'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'A', 'V', 'E', 'f', 'm', 't', ' '};

    private final HttpServer server;
    private final ObjectMapper mapper = new ObjectMapper();
    final List<JsonNode> imageRequests = new CopyOnWriteArrayList<>();
    final List<String> imageAuthHeaders = new CopyOnWriteArrayList<>();
    final List<JsonNode> audioRequests = new CopyOnWriteArrayList<>();
    final List<String> audioAuthHeaders = new CopyOnWriteArrayList<>();
    volatile int imageStatus = 200;
    volatile int audioStatus = 200;
    volatile int dashscopeStatus = 200;
    final List<JsonNode> dashscopeRequests = new CopyOnWriteArrayList<>();
    final List<String> dashscopeAuthHeaders = new CopyOnWriteArrayList<>();
    final List<JsonNode> qwenAudioRequests = new CopyOnWriteArrayList<>();
    final List<String> qwenAudioAuthHeaders = new CopyOnWriteArrayList<>();
    /** When set, image requests block until it is counted down. */
    volatile CountDownLatch imageGate;

    FakeUpstream() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/images/generations", this::image);
        server.createContext("/v1/audio/speech", this::speech);
        server.createContext("/v1/chat/completions", this::mimo);
        server.createContext("/api/v1/services/aigc/multimodal-generation/generation", this::dashscope);
        server.createContext("/api/v1/services/audio/tts/SpeechSynthesizer", this::qwenAudio);
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        server.start();
    }

    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private void image(HttpExchange exchange) throws IOException {
        imageRequests.add(mapper.readTree(exchange.getRequestBody()));
        imageAuthHeaders.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
        CountDownLatch gate = imageGate;
        if (gate != null) {
            try {
                gate.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
        }
        if (imageStatus != 200) {
            send(exchange, imageStatus, "application/json", "{\"error\":{\"message\":\"synthetic failure\"}}".getBytes(StandardCharsets.UTF_8));
            return;
        }
        String body = "{\"data\":[{\"b64_json\":\"" + Base64.getEncoder().encodeToString(png()) + "\"}]}";
        send(exchange, 200, "application/json", body.getBytes(StandardCharsets.UTF_8));
    }

    private void speech(HttpExchange exchange) throws IOException {
        audioRequests.add(mapper.readTree(exchange.getRequestBody()));
        audioAuthHeaders.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
        if (audioStatus != 200) {
            send(exchange, audioStatus, "application/json", "{\"error\":\"synthetic\"}".getBytes(StandardCharsets.UTF_8));
            return;
        }
        send(exchange, 200, "audio/mpeg", MP3);
    }

    private void mimo(HttpExchange exchange) throws IOException {
        audioRequests.add(mapper.readTree(exchange.getRequestBody()));
        audioAuthHeaders.add(String.valueOf(exchange.getRequestHeaders().getFirst("api-key")));
        String body = "{\"choices\":[{\"message\":{\"audio\":{\"data\":\"" + Base64.getEncoder().encodeToString(WAV) + "\"}}}]}";
        send(exchange, 200, "application/json", body.getBytes(StandardCharsets.UTF_8));
    }

    /** Qwen-TTS style reply: a real PCM WAV whose data is 2 bytes per input character, returned inline. */
    private void dashscope(HttpExchange exchange) throws IOException {
        JsonNode request = mapper.readTree(exchange.getRequestBody());
        dashscopeRequests.add(request);
        dashscopeAuthHeaders.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
        if (dashscopeStatus != 200) {
            send(exchange, dashscopeStatus, "application/json", "{\"code\":\"Throttling\",\"message\":\"synthetic\"}".getBytes(StandardCharsets.UTF_8));
            return;
        }
        byte[] wav = pcmWav(request.path("input").path("text").asText().length() * 2);
        String body = "{\"output\":{\"finish_reason\":\"stop\",\"audio\":{\"data\":\"" + Base64.getEncoder().encodeToString(wav) + "\",\"url\":\"\"}}}";
        send(exchange, 200, "application/json", body.getBytes(StandardCharsets.UTF_8));
    }

    /** Qwen-Audio SpeechSynthesizer style reply: the same inline WAV shape as Qwen-TTS. */
    private void qwenAudio(HttpExchange exchange) throws IOException {
        JsonNode request = mapper.readTree(exchange.getRequestBody());
        qwenAudioRequests.add(request);
        qwenAudioAuthHeaders.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
        byte[] wav = pcmWav(request.path("input").path("text").asText().length() * 2);
        String body = "{\"output\":{\"finish_reason\":\"stop\",\"audio\":{\"data\":\"" + Base64.getEncoder().encodeToString(wav)
                + "\",\"url\":\"\"}},\"usage\":{\"characters\":1}}";
        send(exchange, 200, "application/json", body.getBytes(StandardCharsets.UTF_8));
    }

    /** 16-bit mono 24 kHz PCM WAV with {@code dataBytes} bytes of samples. */
    static byte[] pcmWav(int dataBytes) {
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(44 + dataBytes).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + dataBytes).put("WAVE".getBytes(StandardCharsets.US_ASCII));
        b.put("fmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16).putShort((short) 1).putShort((short) 1)
                .putInt(24000).putInt(48000).putShort((short) 2).putShort((short) 16);
        b.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(dataBytes);
        for (int i = 0; i < dataBytes; i++) {
            b.put((byte) (i % 7));
        }
        return b.array();
    }

    private static byte[] png() throws IOException {
        BufferedImage image = new BufferedImage(1536, 1024, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.ORANGE);
        g.fillRect(0, 0, 1536, 1024);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    private static void send(HttpExchange exchange, int status, String type, byte[] body) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
