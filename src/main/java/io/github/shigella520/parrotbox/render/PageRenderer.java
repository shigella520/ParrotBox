package io.github.shigella520.parrotbox.render;

import io.github.shigella520.parrotbox.generation.AssetStorage;
import io.github.shigella520.parrotbox.page.PageRecord;
import io.github.shigella520.parrotbox.page.PageUrls;
import io.github.shigella520.parrotbox.settings.Text;
import org.springframework.stereotype.Component;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;

/** Renders the public share page and the not-found/expired notices. */
@Component
public class PageRenderer {
    static final String CSS_PATH = "/share/page.css";
    static final String JS_PATH = "/share/page.js";
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy年M月d日");
    private static final int DESCRIPTION_CHARS = 120;
    private static final int[] DEFAULT_COVER_SIZE = {DefaultCover.WIDTH, DefaultCover.HEIGHT};
    private static final int[] GENERATED_COVER_SIZE = {1536, 1024};

    private final Template page = Template.load("templates/page.html", Set.of("audioMeta", "bodyHtml", "sourceHtml", "ogImageSize"));
    private final Template notice = Template.load("templates/notice.html", Set.of());
    private final String cssUrl = versioned(CSS_PATH);
    private final String jsUrl = versioned(JS_PATH);
    private final PageUrls urls;
    private final AssetStorage storage;

    public PageRenderer(PageUrls urls, AssetStorage storage) {
        this.urls = urls;
        this.storage = storage;
    }

    public String render(PageRecord record) {
        String coverUrl = urls.cover(record);
        String audioUrl = urls.audio(record);
        boolean coverPending = coverUrl == null && record.coverStatus().inProgress();
        boolean audioPending = audioUrl == null && record.audioStatus().inProgress();

        Map<String, String> values = new HashMap<>();
        values.put("title", record.title());
        values.put("description", description(record));
        values.put("subtitle", Text.strip(record.subtitle()));
        values.put("subtitleHidden", Text.isBlank(record.subtitle()) ? "hidden" : "");
        values.put("pageUrl", urls.page(record));
        values.put("ogImageUrl", coverUrl == null ? urls.defaultCover() : coverUrl);
        int[] size = coverUrl == null ? DEFAULT_COVER_SIZE : storage.imageSize(record.coverKey()).orElse(null);
        values.put("ogImageSize", size == null ? "" : ogImageSize(size));
        int[] shown = coverUrl == null ? DEFAULT_COVER_SIZE : (size == null ? GENERATED_COVER_SIZE : size);
        values.put("coverWidth", String.valueOf(shown[0]));
        values.put("coverHeight", String.valueOf(shown[1]));
        values.put("coverUrl", coverUrl == null ? (coverPending ? "" : urls.defaultCover()) : coverUrl);
        values.put("coverHidden", coverPending ? "hidden" : "");
        values.put("placeholderHidden", coverPending ? "" : "hidden");
        values.put("placeholderText", "封面生成中…");
        values.put("coverPending", String.valueOf(coverPending));
        values.put("audioPending", String.valueOf(audioPending));
        values.put("audioUrl", audioUrl == null ? "" : audioUrl);
        values.put("audioHidden", audioUrl == null ? "hidden" : "");
        values.put("audioPendingHidden", audioPending ? "" : "hidden");
        values.put("audioMeta", audioUrl == null ? "" : audioMeta(audioUrl, PageUrls.audioMediaType(PageUrls.extension(record.audioKey()))));
        values.put("statusUrl", "/p/" + record.token() + "/status");
        values.put("sourceHtml", sourceHtml(record));
        values.put("dateLabel", DATE.format(Instant.ofEpochMilli(record.createdAt()).atZone(ZONE)));
        values.put("bodyHtml", MarkdownRenderer.toHtml(record.markdown()));
        values.put("cssUrl", cssUrl);
        values.put("jsUrl", jsUrl);
        return page.render(values);
    }

    public String notice(String heading, String message) {
        return notice.render(Map.of("heading", heading, "message", message, "cssUrl", cssUrl));
    }

    public static String description(PageRecord record) {
        if (!Text.isBlank(record.subtitle())) {
            return record.subtitle().strip();
        }
        String plain = MarkdownRenderer.toPlainText(record.markdown()).replace('\n', ' ');
        return Text.truncate(plain, DESCRIPTION_CHARS);
    }

    private static String sourceHtml(PageRecord record) {
        String name = Text.optional(record.sourceName());
        String url = Text.optional(record.sourceUrl());
        if (name == null && url == null) {
            return "";
        }
        String label = MarkdownRenderer.escape(name != null ? name : url);
        String content = url == null
                ? label
                : "<a href=\"" + MarkdownRenderer.escape(url) + "\" target=\"_blank\" rel=\"noopener noreferrer nofollow\">" + label + "</a>";
        return "<p class=\"eyebrow\">来源 · " + content + "</p>";
    }

    /** Real cover dimensions so link previews do not assume a fixed 1200x630 crop. */
    private static String ogImageSize(int[] size) {
        return "<meta property=\"og:image:width\" content=\"" + size[0] + "\">\n"
                + "    <meta property=\"og:image:height\" content=\"" + size[1] + "\">";
    }

    private static String audioMeta(String audioUrl, String type) {
        String url = MarkdownRenderer.escape(audioUrl);
        return "<meta property=\"og:audio\" content=\"" + url + "\">\n"
                + "    <meta property=\"og:audio:secure_url\" content=\"" + url + "\">\n"
                + "    <meta property=\"og:audio:type\" content=\"" + MarkdownRenderer.escape(type) + "\">";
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
