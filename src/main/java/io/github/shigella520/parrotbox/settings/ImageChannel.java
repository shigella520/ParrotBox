package io.github.shigella520.parrotbox.settings;

/**
 * One cover channel: the provider-specific part of the image settings (where to send the request, with which key
 * and model). Size, quality, format, prompts and timeout are shared by all channels in {@link ImageSettings}.
 * Channels are tried in list order; the first enabled channel that succeeds produces the cover.
 */
public record ImageChannel(
        String id,
        String name,
        boolean enabled,
        String baseUrl,
        String endpointPath,
        String apiKey,
        String model
) {
    public static final int MAX_CHANNELS = 10;
    public static final int MAX_NAME = 40;
    /** Id and name of the channel migrated from the single pre-channel configuration. */
    public static final String LEGACY_ID = "legacy";
    public static final String LEGACY_NAME = "默认渠道";

    /** Trims values and fills the endpoint default. A blank key keeps {@code previous}'s key when given. */
    public ImageChannel normalized(String id, String name, ImageChannel previous) {
        String key = Text.isBlank(apiKey) && previous != null ? previous.apiKey() : Text.strip(apiKey);
        return new ImageChannel(id, name, enabled, Text.strip(baseUrl),
                Text.path(endpointPath, ImageSettings.DEFAULT_ENDPOINT), key, Text.strip(model));
    }
}
