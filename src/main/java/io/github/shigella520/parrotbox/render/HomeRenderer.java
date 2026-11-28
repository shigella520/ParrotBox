package io.github.shigella520.parrotbox.render;

import io.github.shigella520.parrotbox.page.PageUrls;
import io.github.shigella520.parrotbox.stats.StatsService;
import org.springframework.stereotype.Component;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Public home page: product intro plus aggregate usage numbers. */
@Component
public class HomeRenderer {
    static final String HOME_CSS_PATH = "/home/home.css";
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("M月d日", Locale.CHINA);
    private static final long[] STEPS = {1, 2, 5, 10, 20, 50, 100, 200, 500, 1_000, 2_000, 5_000, 10_000, 20_000, 50_000, 100_000};

    private final Template template = Template.load("templates/home.html", Set.of("tilesHtml", "chartHtml"));
    private final PageUrls urls;
    private final String cssUrl = versioned(PageRenderer.CSS_PATH);
    private final String homeCssUrl = versioned(HOME_CSS_PATH);

    public HomeRenderer(PageUrls urls) {
        this.urls = urls;
    }

    public String render(StatsService.Stats stats) {
        return template.render(Map.of(
                "ogImageUrl", urls.defaultCover(),
                "homeUrl", urls.base() + "/",
                "cssUrl", cssUrl,
                "homeCssUrl", homeCssUrl,
                "tilesHtml", tiles(stats),
                "chartHtml", chart(stats.days())
        ));
    }

    static String tiles(StatsService.Stats stats) {
        StringBuilder html = new StringBuilder("<dl class=\"stat-tiles\">");
        tile(html, "累计分享页", stats.pages());
        tile(html, "近 7 天新增", stats.lastSevenDays());
        tile(html, "生成的封面", stats.covers());
        tile(html, "生成的朗读", stats.narrations());
        tile(html, "累计访问", stats.views());
        tile(html, "接入的应用", stats.clients());
        return html.append("</dl>").toString();
    }

    private static void tile(StringBuilder html, String label, long value) {
        html.append("<div class=\"stat-tile\"><dt>").append(MarkdownRenderer.escape(label))
                .append("</dt><dd>").append(MarkdownRenderer.escape(compact(value))).append("</dd></div>");
    }

    /** Full number below 10,000 (with separators), then 万 / 亿 with one decimal. */
    static String compact(long value) {
        if (value < 10_000) {
            return String.format(Locale.ROOT, "%,d", value);
        }
        if (value < 100_000_000) {
            return trimDecimal(value / 10_000.0) + "万";
        }
        return trimDecimal(value / 100_000_000.0) + "亿";
    }

    private static String trimDecimal(double value) {
        String text = String.format(Locale.ROOT, "%.1f", Math.floor(value * 10) / 10);
        return text.endsWith(".0") ? text.substring(0, text.length() - 2) : text;
    }

    /** Axis top and number of intervals (at most 4) on clean steps of 1, 2 or 5 × 10^n. */
    static long[] axis(long max) {
        for (long step : STEPS) {
            long intervals = Math.max(1, (max + step - 1) / step);
            if (intervals <= 4) {
                return new long[]{step * intervals, intervals};
            }
        }
        long step = STEPS[STEPS.length - 1];
        return new long[]{step * 4, 4};
    }

    static String chart(List<StatsService.DayCount> days) {
        long max = days.stream().mapToLong(StatsService.DayCount::count).max().orElse(0);
        long[] axis = axis(max);
        long top = axis[0];
        int intervals = (int) axis[1];
        long step = top / intervals;

        StringBuilder html = new StringBuilder();
        html.append("<div class=\"chart\">");
        html.append("<div class=\"chart-y rows-").append(intervals).append("\" aria-hidden=\"true\">");
        for (int i = intervals; i >= 1; i--) {
            html.append("<span>").append(compact(step * i)).append("</span>");
        }
        html.append("<span class=\"chart-y-zero\">0</span></div>");

        html.append("<div class=\"chart-plot rows-").append(intervals).append("\">");
        html.append("<div class=\"chart-grid\" aria-hidden=\"true\">");
        for (int i = 0; i < intervals; i++) {
            html.append("<span></span>");
        }
        html.append("</div><ol class=\"chart-bars\" aria-label=\"最近 30 天每天新建的分享页\">");
        int size = days.size();
        for (int i = 0; i < size; i++) {
            StatsService.DayCount day = days.get(i);
            String label = (i == size - 1 ? "今天" : DAY.format(day.day()));
            String edge = i < 4 ? " edge-start" : (i >= size - 4 ? " edge-end" : "");
            html.append("<li class=\"chart-col").append(edge).append("\" tabindex=\"0\" aria-label=\"")
                    .append(MarkdownRenderer.escape(label + "新建 " + day.count() + " 个")).append("\">");
            if (day.count() > 0) {
                int percent = (int) Math.max(1, Math.round(day.count() * 100.0 / top));
                html.append("<span class=\"chart-bar h").append(percent).append("\"></span>");
            }
            html.append("<span class=\"chart-tip\" aria-hidden=\"true\"><strong>").append(day.count())
                    .append(" 个</strong>").append(MarkdownRenderer.escape(label)).append("</span></li>");
        }
        html.append("</ol></div>");

        html.append("<div class=\"chart-x\" aria-hidden=\"true\"><span>")
                .append(MarkdownRenderer.escape(DAY.format(days.get(0).day())))
                .append("</span><span>").append(MarkdownRenderer.escape(DAY.format(days.get(size / 2).day())))
                .append("</span><span>今天</span></div>");
        html.append("</div>");

        html.append("<details class=\"chart-table\"><summary>查看每日数据</summary><table><thead><tr><th scope=\"col\">日期</th>")
                .append("<th scope=\"col\">新建分享页</th></tr></thead><tbody>");
        for (int i = size - 1; i >= 0; i--) {
            StatsService.DayCount day = days.get(i);
            html.append("<tr><td>").append(MarkdownRenderer.escape(isoDay(day.day()))).append("</td><td>")
                    .append(day.count()).append("</td></tr>");
        }
        html.append("</tbody></table></details>");
        return html.toString();
    }

    private static String isoDay(LocalDate day) {
        return day.toString();
    }

    private static String versioned(String path) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(Template.readBytes("static" + path));
            return path + "?v=" + HexFormat.of().formatHex(digest).substring(0, 12);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
