package io.github.shigella520.parrotbox.page;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Asset writes are guarded by a job counter: each (re)generation increments it, and a worker may only
 * record its result while its job number is still current. A superseded or deleted job writes nothing.
 */
@Repository
public class PageRepository {
    private final JdbcTemplate jdbc;

    static final RowMapper<PageRecord> MAPPER = (rs, row) -> new PageRecord(
            rs.getLong("id"),
            rs.getString("token"),
            nullableLong(rs, "client_id"),
            rs.getString("title"),
            rs.getString("subtitle"),
            rs.getString("markdown"),
            rs.getString("source_name"),
            rs.getString("source_url"),
            rs.getString("image_style"),
            rs.getString("status"),
            AssetStatus.valueOf(rs.getString("cover_status")),
            rs.getLong("cover_job"),
            rs.getString("cover_key"),
            rs.getLong("cover_version"),
            rs.getString("cover_error"),
            AssetStatus.valueOf(rs.getString("audio_status")),
            rs.getLong("audio_job"),
            rs.getString("audio_key"),
            rs.getString("audio_format"),
            rs.getLong("audio_version"),
            rs.getString("audio_error"),
            rs.getInt("audio_truncated") == 1,
            rs.getLong("view_count"),
            nullableLong(rs, "expires_at"),
            rs.getLong("created_at"),
            rs.getLong("updated_at"),
            nullableLong(rs, "revoked_at")
    );

    public PageRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long insert(NewPage page, long now) {
        GeneratedKeyHolder holder = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement s = connection.prepareStatement("""
                    INSERT INTO page (token, client_id, title, subtitle, markdown, source_name, source_url, image_style,
                                      status, cover_status, cover_error, audio_status, audio_error,
                                      expires_at, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'ACTIVE', ?, ?, ?, ?, ?, ?, ?)
                    """, Statement.RETURN_GENERATED_KEYS);
            s.setString(1, page.token());
            if (page.clientId() == null) {
                s.setNull(2, Types.INTEGER);
            } else {
                s.setLong(2, page.clientId());
            }
            s.setString(3, page.title());
            s.setString(4, page.subtitle());
            s.setString(5, page.markdown());
            s.setString(6, page.sourceName());
            s.setString(7, page.sourceUrl());
            s.setString(8, page.imageStyle());
            s.setString(9, AssetStatus.SKIPPED.name());
            s.setString(10, page.coverSkipReason());
            s.setString(11, AssetStatus.SKIPPED.name());
            s.setString(12, page.audioSkipReason());
            if (page.expiresAt() == null) {
                s.setNull(13, Types.INTEGER);
            } else {
                s.setLong(13, page.expiresAt());
            }
            s.setLong(14, now);
            s.setLong(15, now);
            return s;
        }, holder);
        return holder.getKey().longValue();
    }

    public Optional<PageRecord> findByToken(String token) {
        return jdbc.query("SELECT * FROM page WHERE token = ?", MAPPER, token).stream().findFirst();
    }

    public Optional<PageRecord> findById(long id) {
        return jdbc.query("SELECT * FROM page WHERE id = ?", MAPPER, id).stream().findFirst();
    }

    public List<PageRecord> list(PageQuery query) {
        List<Object> args = new ArrayList<>();
        String where = where(query, args);
        args.add(query.limit());
        args.add(query.offset());
        return jdbc.query("SELECT * FROM page" + where + " ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?",
                MAPPER, args.toArray());
    }

    public long count(PageQuery query) {
        List<Object> args = new ArrayList<>();
        String where = where(query, args);
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM page" + where, Long.class, args.toArray());
        return count == null ? 0 : count;
    }

    private String where(PageQuery query, List<Object> args) {
        List<String> clauses = new ArrayList<>();
        if (query.clientId() != null) {
            clauses.add("client_id = ?");
            args.add(query.clientId());
        }
        if (query.lifecycle() != null) {
            switch (query.lifecycle()) {
                case "revoked" -> clauses.add("status = 'REVOKED'");
                case "expired" -> {
                    clauses.add("status = 'ACTIVE' AND expires_at IS NOT NULL AND expires_at <= ?");
                    args.add(query.now());
                }
                case "active" -> {
                    clauses.add("status = 'ACTIVE' AND (expires_at IS NULL OR expires_at > ?)");
                    args.add(query.now());
                }
                default -> throw new IllegalArgumentException("Unknown status filter.");
            }
        }
        if (query.search() != null) {
            clauses.add("(title LIKE ? ESCAPE '\\' OR token = ?)");
            args.add("%" + query.search().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
            args.add(query.search());
        }
        return clauses.isEmpty() ? "" : " WHERE " + String.join(" AND ", clauses);
    }

    /** Starts a new cover job and returns its number. */
    public long queueCover(long id, long now) {
        jdbc.update("UPDATE page SET cover_job = cover_job + 1, cover_status = 'PENDING', cover_error = NULL, updated_at = ? WHERE id = ?",
                now, id);
        return jdbc.queryForObject("SELECT cover_job FROM page WHERE id = ?", Long.class, id);
    }

    public long queueAudio(long id, long now) {
        jdbc.update("UPDATE page SET audio_job = audio_job + 1, audio_status = 'PENDING', audio_error = NULL, updated_at = ? WHERE id = ?",
                now, id);
        return jdbc.queryForObject("SELECT audio_job FROM page WHERE id = ?", Long.class, id);
    }

    public boolean markCoverGenerating(long id, long job, long now) {
        return jdbc.update("UPDATE page SET cover_status = 'GENERATING', updated_at = ? WHERE id = ? AND cover_job = ? AND cover_status = 'PENDING'",
                now, id, job) == 1;
    }

    public boolean markAudioGenerating(long id, long job, long now) {
        return jdbc.update("UPDATE page SET audio_status = 'GENERATING', updated_at = ? WHERE id = ? AND audio_job = ? AND audio_status = 'PENDING'",
                now, id, job) == 1;
    }

    public boolean completeCover(long id, long job, String key, long now) {
        return jdbc.update("""
                UPDATE page SET cover_status = 'READY', cover_key = ?, cover_version = cover_job, cover_error = NULL, updated_at = ?
                WHERE id = ? AND cover_job = ?
                """, key, now, id, job) == 1;
    }

    public boolean completeAudio(long id, long job, String key, String format, boolean truncated, long now) {
        return jdbc.update("""
                UPDATE page SET audio_status = 'READY', audio_key = ?, audio_format = ?, audio_version = audio_job,
                                audio_truncated = ?, audio_error = NULL, updated_at = ?
                WHERE id = ? AND audio_job = ?
                """, key, format, truncated ? 1 : 0, now, id, job) == 1;
    }

    public void failCover(long id, long job, String error, long now) {
        jdbc.update("UPDATE page SET cover_status = 'FAILED', cover_error = ?, updated_at = ? WHERE id = ? AND cover_job = ?",
                error, now, id, job);
    }

    public void failAudio(long id, long job, String error, long now) {
        jdbc.update("UPDATE page SET audio_status = 'FAILED', audio_error = ?, updated_at = ? WHERE id = ? AND audio_job = ?",
                error, now, id, job);
    }

    /** Jobs do not survive a restart; mark them failed so they can be regenerated deliberately. */
    public int failInterruptedJobs(long now) {
        int covers = jdbc.update("UPDATE page SET cover_status = 'FAILED', cover_error = 'Interrupted by a service restart.', updated_at = ? WHERE cover_status IN ('PENDING', 'GENERATING')", now);
        int audios = jdbc.update("UPDATE page SET audio_status = 'FAILED', audio_error = 'Interrupted by a service restart.', updated_at = ? WHERE audio_status IN ('PENDING', 'GENERATING')", now);
        return covers + audios;
    }

    public void setStatus(long id, String status, Long revokedAt, long now) {
        jdbc.update("UPDATE page SET status = ?, revoked_at = ?, updated_at = ? WHERE id = ?", status, revokedAt, now, id);
    }

    public void setExpiresAt(long id, Long expiresAt, long now) {
        jdbc.update("UPDATE page SET expires_at = ?, updated_at = ? WHERE id = ?", expiresAt, now, id);
    }

    public void incrementViews(long id) {
        jdbc.update("UPDATE page SET view_count = view_count + 1 WHERE id = ?", id);
    }

    public void delete(long id) {
        jdbc.update("DELETE FROM page WHERE id = ?", id);
    }

    public record NewPage(String token, Long clientId, String title, String subtitle, String markdown,
                          String sourceName, String sourceUrl, String imageStyle, Long expiresAt,
                          String coverSkipReason, String audioSkipReason) {
    }

    public record PageQuery(Long clientId, String lifecycle, String search, int limit, int offset, long now) {
    }

    private static Long nullableLong(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }
}
