package io.github.shigella520.parrotbox.settings;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Persists provider settings as JSON rows. Callers receive API keys only through this service. */
@Service
public class SettingsService {
    /** Shared cover settings (and, before channels existed, the only cover provider). */
    private static final String IMAGE = "image";
    private static final String IMAGE_CHANNELS = "image_channels";
    /** Legacy single narration configuration; read only to seed the channel list. */
    private static final String AUDIO = "audio";
    private static final String AUDIO_CHANNELS = "audio_channels";
    private static final String GENERAL = "general";

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public SettingsService(JdbcTemplate jdbc, ObjectMapper objectMapper, Clock clock) {
        this.jdbc = jdbc;
        this.mapper = objectMapper.copy().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        this.clock = clock;
    }

    /** Cover settings shared by all channels. Missing fields from older rows get their defaults. */
    public ImageSettings image() {
        ImageSettings stored = read(IMAGE, ImageSettings.class, ImageSettings.defaults());
        try {
            return stored.normalized(stored);
        } catch (IllegalArgumentException exception) {
            return stored;
        }
    }

    /**
     * Cover channels in priority order. Before the first save, the provider configured in the shared row becomes the
     * only channel, so upgrading keeps covers working without re-entering anything.
     */
    public List<ImageChannel> imageChannels() {
        List<String> rows = jdbc.queryForList("SELECT value FROM settings WHERE name = ?", String.class, IMAGE_CHANNELS);
        if (!rows.isEmpty()) {
            try {
                return List.copyOf(mapper.readValue(rows.get(0), new TypeReference<List<ImageChannel>>() {
                }));
            } catch (JsonProcessingException exception) {
                throw new IllegalStateException("Stored cover channels are unreadable.", exception);
            }
        }
        ImageSettings legacy = image();
        if (Text.isBlank(legacy.baseUrl()) && Text.isBlank(legacy.apiKey()) && Text.isBlank(legacy.model())) {
            return List.of();
        }
        return List.of(new ImageChannel(ImageChannel.LEGACY_ID, ImageChannel.LEGACY_NAME, true, legacy.baseUrl(),
                Text.path(legacy.endpointPath(), ImageSettings.DEFAULT_ENDPOINT), legacy.apiKey(), legacy.model()));
    }

    /** Enabled channels in priority order; empty when cover generation is switched off. */
    public List<ImageChannel> enabledImageChannels() {
        if (!image().enabled()) {
            return List.of();
        }
        return imageChannels().stream().filter(ImageChannel::enabled).toList();
    }

    /** Null when covers are on and at least one enabled channel is ready, otherwise why covers cannot run. */
    public String imageReadinessProblem() {
        ImageSettings shared = image();
        if (!shared.enabled()) {
            return "Cover generation is disabled.";
        }
        List<ImageChannel> enabled = enabledImageChannels();
        if (enabled.isEmpty()) {
            return "No cover channel is enabled.";
        }
        String first = null;
        for (ImageChannel channel : enabled) {
            String problem = shared.forChannel(channel).readinessProblem();
            if (problem == null) {
                return null;
            }
            if (first == null) {
                first = channel.name() + ": " + problem;
            }
        }
        return first;
    }

    /**
     * Replaces the cover channel list. A blank API key keeps the key stored for the same channel id unless
     * {@code clearApiKey} is set.
     */
    public List<ImageChannel> saveImageChannels(List<ImageChannelInput> inputs) {
        if (inputs == null) {
            throw new IllegalArgumentException("channels are required.");
        }
        if (inputs.size() > ImageChannel.MAX_CHANNELS) {
            throw new IllegalArgumentException("At most " + ImageChannel.MAX_CHANNELS + " cover channels are allowed.");
        }
        Map<String, ImageChannel> previous = new HashMap<>();
        imageChannels().forEach(channel -> previous.put(channel.id(), channel));
        Set<String> seen = new HashSet<>();
        List<ImageChannel> saved = new ArrayList<>();
        for (ImageChannelInput input : inputs) {
            if (input == null || input.channel() == null) {
                throw new IllegalArgumentException("Each channel needs settings.");
            }
            String id = channelId(input.channel().id(), seen);
            String name = channelName(input.channel().name(), ImageChannel.MAX_NAME);
            saved.add(input.channel().normalized(id, name, input.clearApiKey() ? null : previous.get(id)));
        }
        write(IMAGE_CHANNELS, saved);
        // The channel list now owns the provider settings; drop the migrated copy so a deleted key is really gone.
        ImageSettings shared = image();
        if (!Text.isBlank(shared.baseUrl()) || !Text.isBlank(shared.apiKey()) || !Text.isBlank(shared.model())) {
            write(IMAGE, new ImageSettings(shared.enabled(), "", ImageSettings.DEFAULT_ENDPOINT, "", "", shared.imageSize(),
                    shared.quality(), shared.outputFormat(), shared.stylePrompt(), shared.promptTemplate(),
                    shared.requestTimeoutSeconds()));
        }
        return List.copyOf(saved);
    }

    /** The stored cover channel with this id, or null. Used to fill in a saved key when testing an unsaved form. */
    public ImageChannel imageChannel(String id) {
        if (Text.isBlank(id)) {
            return null;
        }
        return imageChannels().stream().filter(channel -> channel.id().equals(id.strip())).findFirst().orElse(null);
    }

    /**
     * Narration channels in priority order. Before the first save, a stored legacy configuration becomes the only
     * channel, so upgrading keeps narration working without re-entering anything.
     */
    public List<AudioChannel> audioChannels() {
        List<String> rows = jdbc.queryForList("SELECT value FROM settings WHERE name = ?", String.class, AUDIO_CHANNELS);
        if (!rows.isEmpty()) {
            try {
                return List.copyOf(mapper.readValue(rows.get(0), new TypeReference<List<AudioChannel>>() {
                }));
            } catch (JsonProcessingException exception) {
                throw new IllegalStateException("Stored narration channels are unreadable.", exception);
            }
        }
        List<String> legacy = jdbc.queryForList("SELECT value FROM settings WHERE name = ?", String.class, AUDIO);
        if (legacy.isEmpty()) {
            return List.of();
        }
        AudioSettings settings = read(AUDIO, AudioSettings.class, AudioSettings.defaults());
        try {
            // Fill defaults the old format may lack; the stored key is kept.
            settings = settings.normalized(settings);
        } catch (IllegalArgumentException exception) {
            // Use the stored values as they are; the admin can fix and save them as a channel.
        }
        return List.of(new AudioChannel("legacy", AudioChannel.defaultName(settings), settings));
    }

    /** Enabled channels in priority order. */
    public List<AudioChannel> enabledAudioChannels() {
        return audioChannels().stream().filter(channel -> channel.settings().enabled()).toList();
    }

    /** Null when at least one enabled channel is ready, otherwise why narration cannot run. */
    public String audioReadinessProblem() {
        List<AudioChannel> enabled = enabledAudioChannels();
        if (enabled.isEmpty()) {
            return "Narration is disabled.";
        }
        String first = null;
        for (AudioChannel channel : enabled) {
            String problem = channel.settings().readinessProblem();
            if (problem == null) {
                return null;
            }
            if (first == null) {
                first = channel.name() + ": " + problem;
            }
        }
        return first;
    }

    /**
     * Replaces the channel list. A blank API key keeps the key stored for the same channel id unless
     * {@code clearApiKey} is set.
     */
    public List<AudioChannel> saveAudioChannels(List<AudioChannelInput> inputs) {
        if (inputs == null) {
            throw new IllegalArgumentException("channels are required.");
        }
        if (inputs.size() > AudioChannel.MAX_CHANNELS) {
            throw new IllegalArgumentException("At most " + AudioChannel.MAX_CHANNELS + " narration channels are allowed.");
        }
        Map<String, AudioSettings> previous = new HashMap<>();
        audioChannels().forEach(channel -> previous.put(channel.id(), channel.settings()));
        Set<String> seen = new HashSet<>();
        List<AudioChannel> saved = new ArrayList<>();
        for (AudioChannelInput input : inputs) {
            if (input == null || input.settings() == null) {
                throw new IllegalArgumentException("Each channel needs settings.");
            }
            String id = channelId(input.id(), seen);
            String name = channelName(input.name(), AudioChannel.MAX_NAME);
            AudioSettings normalized = input.settings().normalized(input.clearApiKey() ? null : previous.get(id));
            saved.add(new AudioChannel(id, name, normalized));
        }
        write(AUDIO_CHANNELS, saved);
        return List.copyOf(saved);
    }

    /** The stored channel with this id, or null. Used to fill in a saved key when testing an unsaved form. */
    public AudioSettings audioChannelSettings(String id) {
        if (Text.isBlank(id)) {
            return null;
        }
        return audioChannels().stream().filter(channel -> channel.id().equals(id.strip()))
                .map(AudioChannel::settings).findFirst().orElse(null);
    }

    /** A submitted channel id, or a new one when blank; ids must be unique within one list. */
    private String channelId(String requested, Set<String> seen) {
        String id = Text.isBlank(requested) ? newChannelId() : requested.strip();
        if (!id.matches("[A-Za-z0-9_-]{1,32}") || !seen.add(id)) {
            throw new IllegalArgumentException("Channel ids must be unique.");
        }
        return id;
    }

    private static String channelName(String requested, int max) {
        String name = Text.strip(requested);
        if (name.isEmpty() || name.length() > max) {
            throw new IllegalArgumentException("Channel names must be 1-" + max + " characters.");
        }
        return name;
    }

    private String newChannelId() {
        byte[] bytes = new byte[6];
        random.nextBytes(bytes);
        return "ch-" + HexFormat.of().formatHex(bytes);
    }

    public GeneralSettings general() {
        return read(GENERAL, GeneralSettings.class, GeneralSettings.defaults());
    }

    /** Saves the shared cover settings. Provider fields of the stored row are kept for the legacy migration. */
    public ImageSettings saveImage(ImageSettings request) {
        ImageSettings normalized = request.sharedWith(image());
        write(IMAGE, normalized);
        return normalized;
    }

    public GeneralSettings saveGeneral(GeneralSettings request) {
        GeneralSettings normalized = request.normalized();
        write(GENERAL, normalized);
        return normalized;
    }

    private <T> T read(String name, Class<T> type, T fallback) {
        List<String> rows = jdbc.queryForList("SELECT value FROM settings WHERE name = ?", String.class, name);
        if (rows.isEmpty()) {
            return fallback;
        }
        try {
            return mapper.readValue(rows.get(0), type);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Stored settings '" + name + "' are unreadable.", exception);
        }
    }

    private void write(String name, Object value) {
        String json;
        try {
            json = mapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot serialize settings.", exception);
        }
        jdbc.update("""
                INSERT INTO settings (name, value, updated_at) VALUES (?, ?, ?)
                ON CONFLICT(name) DO UPDATE SET value = excluded.value, updated_at = excluded.updated_at
                """, name, json, clock.millis());
    }
}
