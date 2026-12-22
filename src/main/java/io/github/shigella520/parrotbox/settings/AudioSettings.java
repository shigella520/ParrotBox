package io.github.shigella520.parrotbox.settings;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.util.Locale;

/** Narration (TTS) provider settings. */
public record AudioSettings(
        boolean enabled,
        String providerType,
        String baseUrl,
        String endpointPath,
        String apiKey,
        String model,
        String voice,
        double speed,
        int pitch,
        String style,
        String outputFormat,
        int requestTimeoutSeconds,
        int maxChars
) {
    public static final String OPENAI = "OPENAI_COMPATIBLE";
    public static final String MIMO = "MIMO_TTS";
    public static final String OPENAI_ENDPOINT = "/v1/audio/speech";
    public static final String MIMO_ENDPOINT = "/v1/chat/completions";
    public static final String MIMO_BASE_URL = "https://api.xiaomimimo.com";
    public static final String MIMO_MODEL = "mimo-v2.5-tts";
    /** Alibaba Cloud Model Studio (DashScope) Qwen-TTS, non-streaming multimodal-generation API. */
    public static final String DASHSCOPE = "DASHSCOPE_QWEN_TTS";
    public static final String DASHSCOPE_BASE_URL = "https://dashscope.aliyuncs.com";
    public static final String DASHSCOPE_ENDPOINT = "/api/v1/services/aigc/multimodal-generation/generation";
    public static final String DASHSCOPE_MODEL = "qwen3-tts-flash";
    public static final String DASHSCOPE_LANGUAGE = "Chinese";

    public static AudioSettings defaults() {
        return new AudioSettings(false, OPENAI, "", OPENAI_ENDPOINT, "", "", "zh-CN-YunxiNeural", 1.0, 0,
                "", "mp3", 180, 8000);
    }

    @JsonIgnore
    public boolean isMimo() {
        return MIMO.equals(providerType);
    }

    @JsonIgnore
    public boolean isDashScope() {
        return DASHSCOPE.equals(providerType);
    }

    public AudioSettings normalized(AudioSettings previous) {
        String type = Text.orDefault(providerType, OPENAI).toUpperCase(Locale.ROOT);
        if (type.equals("OPENAI_SPEECH")) {
            type = OPENAI;
        }
        if (!type.equals(OPENAI) && !type.equals(MIMO) && !type.equals(DASHSCOPE)) {
            throw new IllegalArgumentException("Audio provider type must be OPENAI_COMPATIBLE, MIMO_TTS or DASHSCOPE_QWEN_TTS.");
        }
        boolean mimo = type.equals(MIMO);
        boolean dashscope = type.equals(DASHSCOPE);
        // Qwen-TTS returns WAV only.
        String format = dashscope ? "wav" : Text.orDefault(outputFormat, mimo ? "wav" : "mp3").toLowerCase(Locale.ROOT);
        if (!format.equals("mp3") && !format.equals("wav")) {
            throw new IllegalArgumentException("Audio output format must be mp3 or wav.");
        }
        if (speed < 0.5 || speed > 2.5) {
            throw new IllegalArgumentException("Audio speed must be between 0.5 and 2.5.");
        }
        if (requestTimeoutSeconds < 10 || requestTimeoutSeconds > 1800) {
            throw new IllegalArgumentException("Audio request timeout must be between 10 and 1800 seconds.");
        }
        if (maxChars < 100 || maxChars > 50_000) {
            throw new IllegalArgumentException("Narration length limit must be between 100 and 50000 characters.");
        }
        String key = Text.isBlank(apiKey) && previous != null ? previous.apiKey() : Text.strip(apiKey);
        return new AudioSettings(
                enabled,
                type,
                Text.orDefault(baseUrl, mimo ? MIMO_BASE_URL : dashscope ? DASHSCOPE_BASE_URL : ""),
                Text.path(endpointPath, mimo ? MIMO_ENDPOINT : dashscope ? DASHSCOPE_ENDPOINT : OPENAI_ENDPOINT),
                key,
                Text.orDefault(model, mimo ? MIMO_MODEL : dashscope ? DASHSCOPE_MODEL : ""),
                Text.strip(voice),
                speed,
                pitch,
                dashscope ? Text.orDefault(style, DASHSCOPE_LANGUAGE) : Text.strip(style),
                format,
                requestTimeoutSeconds,
                maxChars
        );
    }

    public String readinessProblem() {
        if (!enabled) {
            return "Narration is disabled.";
        }
        if (Text.isBlank(baseUrl)) {
            return "Audio provider base URL is not configured.";
        }
        if (Text.isBlank(voice)) {
            return "Audio provider voice is not configured.";
        }
        if (isMimo() && Text.isBlank(apiKey)) {
            return "MiMo TTS API key is not configured.";
        }
        if (isDashScope() && Text.isBlank(apiKey)) {
            return "DashScope API key is not configured.";
        }
        return null;
    }

    public AudioSettings withApiKey(String key) {
        return new AudioSettings(enabled, providerType, baseUrl, endpointPath, key, model, voice, speed, pitch,
                style, outputFormat, requestTimeoutSeconds, maxChars);
    }
}
