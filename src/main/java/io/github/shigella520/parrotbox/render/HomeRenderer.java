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
        tile(html, "分享页", stats.pages());
        tile(html, "7 天新增", stats.lastSevenDays());
        tile(html, "累计访问", stats.views());
        tile(html, "接入应用", stats.clients());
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

    /**
     * A compact 30-day trend: bars scaled to the busiest day, no axis. The total and peak are printed, each bar
     * carries its value on hover/focus, and a visually hidden table keeps every value readable without hovering.
     */
    static String chart(List<StatsService.DayCount> days) {
        long max = days.stream().mapToLong(StatsService.DayCount::count).max().orElse(0);
        long total = days.stream().mapToLong(StatsService.DayCount::count).sum();
        int size = days.size();

        StringBuilder html = new StringBuilder("<div class=\"trend\">");
        html.append("<div class=\"trend-head\"><span class=\"trend-title\">最近 30 天新建</span><span class=\"trend-sum\">")
                .append(total == 0 ? "暂无新建" : "共 " + compact(total) + " 个 · 单日最多 " + compact(max) + " 个")
                .append("</span></div>");
        html.append("<ol class=\"trend-bars\" aria-label=\"最近 30 天每天新建的分享页\">");
        for (int i = 0; i < size; i++) {
            StatsService.DayCount day = days.get(i);
            String label = i == size - 1 ? "今天" : DAY.format(day.day());
            String edge = i < 4 ? " edge-start" : (i >= size - 4 ? " edge-end" : "");
            html.append("<li class=\"chart-col").append(edge).append("\" tabindex=\"0\" aria-label=\"")
                    .append(MarkdownRenderer.escape(label + "新建 " + day.count() + " 个")).append("\">");
            if (day.count() > 0) {
                int percent = (int) Math.max(4, Math.round(day.count() * 100.0 / max));
                html.append("<span class=\"chart-bar h").append(percent).append("\"></span>");
            }
            html.append("<span class=\"chart-tip\" aria-hidden=\"true\"><strong>").append(day.count())
                    .append(" 个</strong>").append(MarkdownRenderer.escape(label)).append("</span></li>");
        }
        html.append("</ol><div class=\"trend-x\" aria-hidden=\"true\"><span>")
                .append(MarkdownRenderer.escape(DAY.format(days.get(0).day()))).append("</span><span>今天</span></div>");

        html.append("<table class=\"sr-only\"><caption>最近 30 天每天新建的分享页</caption><thead><tr><th scope=\"col\">日期</th>")
                .append("<th scope=\"col\">新建分享页</th></tr></thead><tbody>");
        for (int i = size - 1; i >= 0; i--) {
            StatsService.DayCount day = days.get(i);
            html.append("<tr><td>").append(MarkdownRenderer.escape(isoDay(day.day()))).append("</td><td>")
                    .append(day.count()).append("</td></tr>");
        }
        return html.append("</tbody></table></div>").toString();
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
