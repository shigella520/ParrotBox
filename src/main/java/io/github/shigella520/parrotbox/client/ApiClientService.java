package io.github.shigella520.parrotbox.client;

import io.github.shigella520.parrotbox.NotFoundException;
import io.github.shigella520.parrotbox.settings.Text;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Clock;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

/** Callers authenticate with a random key; only its SHA-256 hash is stored. */
@Service
public class ApiClientService {
    public static final String KEY_PREFIX = "pb_";
    private static final long LAST_USED_RESOLUTION_MS = 60_000;

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    private static final RowMapper<ApiClient> MAPPER = (rs, row) -> new ApiClient(
            rs.getLong("id"),
            rs.getString("name"),
            rs.getString("key_prefix"),
            rs.getInt("enabled") == 1,
            rs.getLong("created_at"),
            nullableLong(rs, "last_used_at"),
            rs.getLong("page_count")
    );

    private static final String SELECT = """
            SELECT c.id, c.name, c.key_prefix, c.enabled, c.created_at, c.last_used_at,
                   (SELECT COUNT(*) FROM page p WHERE p.client_id = c.id) AS page_count
            FROM api_client c
            """;

    public ApiClientService(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public List<ApiClient> list() {
        return jdbc.query(SELECT + " ORDER BY c.id", MAPPER);
    }

    public Optional<ApiClient> find(long id) {
        return jdbc.query(SELECT + " WHERE c.id = ?", MAPPER, id).stream().findFirst();
    }

    public CreatedClient create(String name) {
        String normalized = Text.strip(name);
        if (normalized.isEmpty() || normalized.length() > 80) {
            throw new IllegalArgumentException("Client name must be 1-80 characters.");
        }
        byte[] bytes = new byte[24];
        random.nextBytes(bytes);
        String key = KEY_PREFIX + HexFormat.of().formatHex(bytes);
        String prefix = key.substring(0, KEY_PREFIX.length() + 6);
        GeneratedKeyHolder holder = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement(
                    "INSERT INTO api_client (name, key_prefix, key_hash, enabled, created_at) VALUES (?, ?, ?, 1, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            statement.setString(1, normalized);
            statement.setString(2, prefix);
            statement.setString(3, hash(key));
            statement.setLong(4, clock.millis());
            return statement;
        }, holder);
        long id = holder.getKey().longValue();
        return new CreatedClient(find(id).orElseThrow(), key);
    }

    public ApiClient setEnabled(long id, boolean enabled) {
        if (jdbc.update("UPDATE api_client SET enabled = ? WHERE id = ?", enabled ? 1 : 0, id) == 0) {
            throw new NotFoundException("Client was not found.");
        }
        return find(id).orElseThrow();
    }

    public ApiClient rename(long id, String name) {
        String normalized = Text.strip(name);
        if (normalized.isEmpty() || normalized.length() > 80) {
            throw new IllegalArgumentException("Client name must be 1-80 characters.");
        }
        if (jdbc.update("UPDATE api_client SET name = ? WHERE id = ?", normalized, id) == 0) {
            throw new NotFoundException("Client was not found.");
        }
        return find(id).orElseThrow();
    }

    /** Deleting a client keeps its pages; they stay manageable from the admin UI. */
    public void delete(long id) {
        if (jdbc.update("DELETE FROM api_client WHERE id = ?", id) == 0) {
            throw new NotFoundException("Client was not found.");
        }
    }

    /** Resolves an enabled client from a raw key, or empty. */
    public Optional<ApiClient> authenticate(String key) {
        if (Text.isBlank(key) || !key.strip().startsWith(KEY_PREFIX) || key.length() > 200) {
            return Optional.empty();
        }
        Optional<ApiClient> client = jdbc.query(SELECT + " WHERE c.key_hash = ? AND c.enabled = 1", MAPPER,
                hash(key.strip())).stream().findFirst();
        client.ifPresent(found -> {
            long now = clock.millis();
            if (found.lastUsedAt() == null || now - found.lastUsedAt() > LAST_USED_RESOLUTION_MS) {
                jdbc.update("UPDATE api_client SET last_used_at = ? WHERE id = ?", now, found.id());
            }
        });
        return client;
    }

    static String hash(String key) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(key.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    public record ApiClient(long id, String name, String keyPrefix, boolean enabled, long createdAt,
                            Long lastUsedAt, long pageCount) {
    }

    public record CreatedClient(ApiClient client, String key) {
    }

    private static Long nullableLong(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }
}
