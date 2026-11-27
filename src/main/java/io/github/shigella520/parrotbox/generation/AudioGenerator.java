package io.github.shigella520.parrotbox.generation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.shigella520.parrotbox.settings.AudioSettings;
import io.github.shigella520.parrotbox.settings.Text;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Text to speech through an OpenAI {@code /v1/audio/speech} compatible endpoint or MiMo TTS
 * ({@code /v1/chat/completions} with an audio block), mirroring LinkPeek's providers.
 */
@Component
public class AudioGenerator {
    private static final Logger log = LoggerFactory.getLogger(AudioGenerator.class);
    static final long MAX_AUDIO_BYTES = 60L * 1024 * 1024;

    private final HttpClient httpClient;
    private final ObjectMapper mapper;

    public AudioGenerator(HttpClient httpClient, ObjectMapper mapper) {
        this.httpClient = httpClient;
        this.mapper = mapper;
    }

    public GeneratedAudio generate(AudioSettings settings, String text) throws IOException, InterruptedException {
        long started = System.nanoTime();
        byte[] audio = settings.isMimo() ? mimo(settings, text) : openAi(settings, text);
        if (audio.length == 0) {
            throw new UpstreamException("Audio provider returned no audio.");
        }
        if (audio.length > MAX_AUDIO_BYTES) {
            throw new UpstreamException("Audio response exceeded 60 MB.");
        }
        String format = detectFormat(audio, settings.outputFormat());
        long durationMs = (System.nanoTime() - started) / 1_000_000;
        log.info("audio_request_success provider={} durationMs={} bytes={} format={}", settings.providerType(),
                durationMs, audio.length, format);
        return new GeneratedAudio(audio, format, durationMs);
    }

    private byte[] openAi(AudioSettings settings, String text) throws IOException, InterruptedException {
        URI endpoint = Upstream.endpoint(settings.baseUrl(), settings.endpointPath());
        Map<String, Object> body = new LinkedHashMap<>();
        if (!Text.isBlank(settings.model())) {
            body.put("model", settings.model());
        }
        body.put("input", text);
        body.put("voice", settings.voice());
        body.put("speed", settings.speed());
        body.put("pitch", settings.pitch());
        if (!Text.isBlank(settings.style())) {
            body.put("style", settings.style());
        }
        body.put("response_format", settings.outputFormat());
        HttpRequest.Builder request = HttpRequest.newBuilder(endpoint)
                .timeout(Upstream.timeout(settings.requestTimeoutSeconds()))
                .header("Accept", "audio/mpeg, audio/*")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(body)));
        if (!Text.isBlank(settings.apiKey())) {
            request.header("Authorization", "Bearer " + settings.apiKey());
        }
        log.info("audio_request_start provider=openai model={} voice={} endpoint={} chars={}", settings.model(),
                settings.voice(), endpoint, text.length());
        HttpResponse<byte[]> response = Upstream.send(httpClient, request.build(), settings.requestTimeoutSeconds());
        if (response.statusCode() >= 400) {
            log.warn("audio_request_http_error status={} requestId={}", response.statusCode(),
                    Upstream.requestId(response.headers()));
            throw Upstream.httpError("Audio provider", response);
        }
        String type = response.headers().firstValue("Content-Type").orElse("").toLowerCase(Locale.ROOT);
        byte[] bytes = response.body() == null ? new byte[0] : response.body();
        if (!type.startsWith("audio/") && detectFormat(bytes, null) == null) {
            throw new UpstreamException("Audio provider returned non-audio content (" + (type.isEmpty() ? "no type" : type) + ").");
        }
        return bytes;
    }

    private byte[] mimo(AudioSettings settings, String text) throws IOException, InterruptedException {
        URI endpoint = Upstream.endpoint(settings.baseUrl(), settings.endpointPath());
        String tag = stripBrackets(Text.strip(settings.style()));
        String content = tag.isEmpty() || text.stripLeading().startsWith("(") || text.stripLeading().startsWith("（")
                ? text
                : "(" + tag + ")" + text;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", Text.orDefault(settings.model(), AudioSettings.MIMO_MODEL));
        body.put("messages", List.of(Map.of("role", "assistant", "content", content)));
        body.put("audio", Map.of("format", settings.outputFormat(), "voice", Text.orDefault(settings.voice(), "mimo_default")));
        HttpRequest.Builder request = HttpRequest.newBuilder(endpoint)
                .timeout(Upstream.timeout(settings.requestTimeoutSeconds()))
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(body)));
        if (!Text.isBlank(settings.apiKey())) {
            request.header("api-key", settings.apiKey());
        }
        log.info("audio_request_start provider=mimo model={} voice={} endpoint={} chars={}", body.get("model"),
                settings.voice(), endpoint, text.length());
        HttpResponse<byte[]> response = Upstream.send(httpClient, request.build(), settings.requestTimeoutSeconds());
        if (response.statusCode() >= 400) {
            log.warn("audio_request_http_error status={} requestId={}", response.statusCode(),
                    Upstream.requestId(response.headers()));
            throw Upstream.httpError("MiMo TTS", response);
        }
        JsonNode data = mapper.readTree(response.body()).path("choices").path(0).path("message").path("audio").path("data");
        if (!data.isTextual() || data.asText().isBlank()) {
            throw new UpstreamException("MiMo TTS response did not include choices[0].message.audio.data.");
        }
        try {
            return Base64.getMimeDecoder().decode(data.asText());
        } catch (IllegalArgumentException exception) {
            throw new UpstreamException("MiMo TTS returned invalid base64 audio.");
        }
    }

    private static String stripBrackets(String value) {
        if (value.length() >= 2 && ((value.startsWith("(") && value.endsWith(")"))
                || (value.startsWith("（") && value.endsWith("）"))
                || (value.startsWith("[") && value.endsWith("]")))) {
            return value.substring(1, value.length() - 1).strip();
        }
        return value;
    }

    /** Detects mp3/wav from magic bytes; falls back to the configured format, or null when unknown. */
    static String detectFormat(byte[] bytes, String fallback) {
        if (bytes.length >= 12 && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                && bytes[8] == 'W' && bytes[9] == 'A' && bytes[10] == 'V' && bytes[11] == 'E') {
            return "wav";
        }
        if (bytes.length >= 3 && bytes[0] == 'I' && bytes[1] == 'D' && bytes[2] == '3') {
            return "mp3";
        }
        if (bytes.length >= 2 && (bytes[0] & 0xff) == 0xff && (bytes[1] & 0xe0) == 0xe0) {
            return "mp3";
        }
        return fallback;
    }

    public record GeneratedAudio(byte[] bytes, String format, long durationMs) {
    }
}
