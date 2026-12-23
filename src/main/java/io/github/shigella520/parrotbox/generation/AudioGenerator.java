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
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Text to speech through an OpenAI {@code /v1/audio/speech} compatible endpoint, MiMo TTS
 * ({@code /v1/chat/completions} with an audio block), DashScope Qwen-TTS (multimodal-generation API) or
 * DashScope Qwen-Audio TTS (SpeechSynthesizer API).
 */
@Component
public class AudioGenerator {
    private static final Logger log = LoggerFactory.getLogger(AudioGenerator.class);
    static final long MAX_AUDIO_BYTES = 60L * 1024 * 1024;
    /** Qwen-TTS accepts at most 600 characters per request; keep a margin. */
    static final int DASHSCOPE_SEGMENT_CHARS = 500;
    /**
     * Qwen-Audio documents 20000 characters per request, but synthesis takes about 30 s per 1000 characters
     * (measured: 1850 Cantonese characters, 59 s), so segments keep each request well inside the timeout.
     */
    static final int QWEN_AUDIO_SEGMENT_CHARS = 1000;
    static final int QWEN_AUDIO_SAMPLE_RATE = 24000;
    private static final int MAX_DOWNLOAD_REDIRECTS = 3;

    private final HttpClient httpClient;
    private final ObjectMapper mapper;
    private final Mp3Encoder mp3;

    public AudioGenerator(HttpClient httpClient, ObjectMapper mapper, Mp3Encoder mp3) {
        this.httpClient = httpClient;
        this.mapper = mapper;
        this.mp3 = mp3;
    }

    public GeneratedAudio generate(AudioSettings settings, String text) throws IOException, InterruptedException {
        long started = System.nanoTime();
        byte[] audio = settings.isMimo() ? mimo(settings, text)
                : settings.isDashScope() || settings.isQwenAudio() ? dashScope(settings, text)
                : openAi(settings, text);
        if (audio.length == 0) {
            throw new UpstreamException("Audio provider returned no audio.");
        }
        if (audio.length > MAX_AUDIO_BYTES) {
            throw new UpstreamException("Audio response exceeded 60 MB.");
        }
        String format = detectFormat(audio, settings.outputFormat());
        if ("wav".equals(format)) {
            // Keep the WAV when the encoder is missing or fails; narration still works, just larger.
            byte[] encoded = mp3.encode(audio);
            if (encoded != null) {
                audio = encoded;
                format = "mp3";
            }
        }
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

    private byte[] dashScope(AudioSettings settings, String text) throws IOException, InterruptedException {
        URI endpoint = Upstream.endpoint(settings.baseUrl(), settings.endpointPath());
        List<String> segments = segments(text, settings.isQwenAudio() ? QWEN_AUDIO_SEGMENT_CHARS : DASHSCOPE_SEGMENT_CHARS);
        if (segments.isEmpty()) {
            throw new UpstreamException("Nothing to narrate.");
        }
        log.info("audio_request_start provider={} model={} voice={} endpoint={} chars={} segments={}",
                settings.isQwenAudio() ? "qwen-audio" : "dashscope", settings.model(), settings.voice(), endpoint,
                text.length(), segments.size());
        List<byte[]> parts = new ArrayList<>();
        long total = 0;
        for (String segment : segments) {
            byte[] part = dashScopeSegment(endpoint, settings, segment);
            total += part.length;
            if (total > MAX_AUDIO_BYTES) {
                throw new UpstreamException("Audio response exceeded 60 MB.");
            }
            parts.add(part);
        }
        return WavFiles.concat(parts);
    }

    private byte[] dashScopeSegment(URI endpoint, AudioSettings settings, String text) throws IOException, InterruptedException {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("text", text);
        input.put("voice", settings.voice());
        Map<String, Object> body = new LinkedHashMap<>();
        if (settings.isQwenAudio()) {
            input.put("format", "wav");
            input.put("sample_rate", QWEN_AUDIO_SAMPLE_RATE);
            String hint = Text.strip(settings.style());
            if (!hint.isEmpty()) {
                // A dialect such as zh-yue (Cantonese); only the first hint is used by the API.
                input.put("language_hints", List.of(hint));
            }
            body.put("model", Text.orDefault(settings.model(), AudioSettings.QWEN_AUDIO_MODEL));
        } else {
            input.put("language_type", Text.orDefault(settings.style(), AudioSettings.DASHSCOPE_LANGUAGE));
            body.put("model", Text.orDefault(settings.model(), AudioSettings.DASHSCOPE_MODEL));
        }
        body.put("input", input);
        HttpRequest request = HttpRequest.newBuilder(endpoint)
                .timeout(Upstream.timeout(settings.requestTimeoutSeconds()))
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + settings.apiKey())
                .POST(HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(body)))
                .build();
        HttpResponse<byte[]> response = Upstream.send(httpClient, request, settings.requestTimeoutSeconds());
        if (response.statusCode() >= 400) {
            log.warn("audio_request_http_error provider=dashscope status={} requestId={}", response.statusCode(),
                    Upstream.requestId(response.headers()));
            throw Upstream.httpError("DashScope", response);
        }
        JsonNode root = mapper.readTree(response.body());
        JsonNode audio = root.path("output").path("audio");
        String data = audio.path("data").asText("");
        if (!data.isBlank()) {
            try {
                return Base64.getMimeDecoder().decode(data);
            } catch (IllegalArgumentException exception) {
                throw new UpstreamException("DashScope returned invalid base64 audio.");
            }
        }
        String url = audio.path("url").asText("");
        if (url.isBlank()) {
            String code = root.path("code").asText("");
            throw new UpstreamException("DashScope response had no audio" + (code.isBlank() ? "." : " (" + code + ")."));
        }
        return download(URI.create(url.strip()), settings.requestTimeoutSeconds());
    }

    /** Downloads a provider-hosted audio file; each hop must resolve to a public address. */
    private byte[] download(URI uri, int timeoutSeconds) throws IOException, InterruptedException {
        URI current = uri;
        for (int hop = 0; hop <= MAX_DOWNLOAD_REDIRECTS; hop++) {
            ImageGenerator.validateDownloadTarget(current);
            HttpRequest request = HttpRequest.newBuilder(current).timeout(Upstream.timeout(timeoutSeconds)).GET().build();
            HttpResponse<byte[]> response = Upstream.send(httpClient, request, timeoutSeconds);
            int status = response.statusCode();
            if (status >= 300 && status < 400) {
                String location = response.headers().firstValue("Location")
                        .orElseThrow(() -> new UpstreamException("Audio URL redirect had no Location."));
                current = current.resolve(location);
                continue;
            }
            if (status >= 400) {
                throw new UpstreamException("Audio URL returned HTTP " + status + ".");
            }
            byte[] bytes = response.body() == null ? new byte[0] : response.body();
            if (bytes.length > MAX_AUDIO_BYTES) {
                throw new UpstreamException("Downloaded audio exceeded 60 MB.");
            }
            return bytes;
        }
        throw new UpstreamException("Audio URL redirected too many times.");
    }

    /**
     * Splits text into segments of at most {@code max} characters, breaking after sentence punctuation where
     * possible and inside a sentence only when one sentence alone is too long.
     */
    static List<String> segments(String text, int max) {
        List<String> sentences = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            current.append(c);
            if ("。！？!?；;\n".indexOf(c) >= 0) {
                sentences.add(current.toString());
                current.setLength(0);
            }
        }
        if (!current.isEmpty()) {
            sentences.add(current.toString());
        }
        List<String> segments = new ArrayList<>();
        StringBuilder segment = new StringBuilder();
        for (String sentence : sentences) {
            if (segment.length() + sentence.length() > max && !segment.isEmpty()) {
                addSegment(segments, segment.toString());
                segment.setLength(0);
            }
            if (sentence.length() > max) {
                for (int i = 0; i < sentence.length(); i += max) {
                    addSegment(segments, sentence.substring(i, Math.min(sentence.length(), i + max)));
                }
                continue;
            }
            segment.append(sentence);
        }
        addSegment(segments, segment.toString());
        return segments;
    }

    private static void addSegment(List<String> segments, String value) {
        String stripped = value.strip();
        if (!stripped.isEmpty()) {
            segments.add(stripped);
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
