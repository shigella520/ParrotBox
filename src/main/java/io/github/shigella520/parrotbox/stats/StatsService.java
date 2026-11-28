package io.github.shigella520.parrotbox.stats;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Aggregate numbers for the public home page. Only counts leave this class: no titles, tokens, client names
 * or anything else that could identify a page or its caller.
 */
@Service
public class StatsService {
    public static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    public static final int DAYS = 30;
    private static final long CACHE_MILLIS = 60_000;

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final AtomicReference<Stats> cache = new AtomicReference<>();

    public StatsService(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public Stats stats() {
        Stats cached = cache.get();
        long now = clock.millis();
        if (cached != null && now - cached.computedAt() < CACHE_MILLIS) {
            return cached;
        }
        Stats fresh = compute(now);
        cache.set(fresh);
        return fresh;
    }

    private Stats compute(long now) {
        Map<String, Object> totals = jdbc.queryForMap("""
                SELECT COUNT(*) AS pages,
                       COALESCE(SUM(CASE WHEN status = 'ACTIVE' AND (expires_at IS NULL OR expires_at > ?) THEN 1 ELSE 0 END), 0) AS active,
                       COALESCE(SUM(CASE WHEN cover_key IS NOT NULL THEN 1 ELSE 0 END), 0) AS covers,
                       COALESCE(SUM(CASE WHEN audio_key IS NOT NULL THEN 1 ELSE 0 END), 0) AS narrations,
                       COALESCE(SUM(view_count), 0) AS views
                FROM page
                """, now);
        Long clients = jdbc.queryForObject("SELECT COUNT(*) FROM api_client WHERE enabled = 1", Long.class);

        LocalDate today = Instant.ofEpochMilli(now).atZone(ZONE).toLocalDate();
        LocalDate first = today.minusDays(DAYS - 1L);
        long since = first.atStartOfDay(ZONE).toInstant().toEpochMilli();
        Map<LocalDate, Long> perDay = new LinkedHashMap<>();
        for (int i = 0; i < DAYS; i++) {
            perDay.put(first.plusDays(i), 0L);
        }
        for (Long createdAt : jdbc.queryForList("SELECT created_at FROM page WHERE created_at >= ?", Long.class, since)) {
            perDay.computeIfPresent(Instant.ofEpochMilli(createdAt).atZone(ZONE).toLocalDate(), (day, count) -> count + 1);
        }
        List<DayCount> days = new ArrayList<>();
        perDay.forEach((day, count) -> days.add(new DayCount(day, count)));
        long lastWeek = days.subList(DAYS - 7, DAYS).stream().mapToLong(DayCount::count).sum();

        return new Stats(
                number(totals.get("pages")),
                number(totals.get("active")),
                number(totals.get("covers")),
                number(totals.get("narrations")),
                number(totals.get("views")),
                clients == null ? 0 : clients,
                lastWeek,
                List.copyOf(days),
                now
        );
    }

    private static long number(Object value) {
        return value instanceof Number n ? n.longValue() : 0;
    }

    public record DayCount(LocalDate day, long count) {
    }

    public record Stats(long pages, long activePages, long covers, long narrations, long views, long clients,
                        long lastSevenDays, List<DayCount> days, long computedAt) {
    }
}
