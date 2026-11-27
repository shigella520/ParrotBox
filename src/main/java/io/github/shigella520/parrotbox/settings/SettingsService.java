package io.github.shigella520.parrotbox.settings;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.List;

/** Persists provider settings as JSON rows. Callers receive API keys only through this service. */
@Service
public class SettingsService {
    private static final String IMAGE = "image";
    private static final String AUDIO = "audio";
    private static final String GENERAL = "general";

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final Clock clock;

    public SettingsService(JdbcTemplate jdbc, ObjectMapper objectMapper, Clock clock) {
        this.jdbc = jdbc;
        this.mapper = objectMapper.copy().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        this.clock = clock;
    }

    public ImageSettings image() {
        return read(IMAGE, ImageSettings.class, ImageSettings.defaults());
    }

    public AudioSettings audio() {
        return read(AUDIO, AudioSettings.class, AudioSettings.defaults());
    }

    public GeneralSettings general() {
        return read(GENERAL, GeneralSettings.class, GeneralSettings.defaults());
    }

    public ImageSettings saveImage(ImageSettings request, boolean clearApiKey) {
        ImageSettings previous = image();
        ImageSettings normalized = request.normalized(clearApiKey ? null : previous);
        write(IMAGE, normalized);
        return normalized;
    }

    public AudioSettings saveAudio(AudioSettings request, boolean clearApiKey) {
        AudioSettings previous = audio();
        AudioSettings normalized = request.normalized(clearApiKey ? null : previous);
        write(AUDIO, normalized);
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
