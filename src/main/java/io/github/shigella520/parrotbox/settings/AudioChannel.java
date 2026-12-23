package io.github.shigella520.parrotbox.settings;

/**
 * One narration channel: a named provider configuration. Channels are tried in list order; the first enabled
 * channel that succeeds produces the narration.
 */
public record AudioChannel(String id, String name, AudioSettings settings) {
    public static final int MAX_CHANNELS = 10;
    public static final int MAX_NAME = 40;

    /** Default display name for a provider type, used for migrated settings. */
    public static String defaultName(AudioSettings settings) {
        if (settings.isMimo()) {
            return "小米 MiMo";
        }
        if (settings.isDashScope()) {
            return "阿里百炼";
        }
        if (settings.isQwenAudio()) {
            return "阿里百炼 Qwen-Audio";
        }
        return "OpenAI 兼容";
    }
}
