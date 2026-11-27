package io.github.shigella520.parrotbox.web;

import io.github.shigella520.parrotbox.page.AssetStatus;
import io.github.shigella520.parrotbox.page.PageRecord;
import io.github.shigella520.parrotbox.page.PageService;
import io.github.shigella520.parrotbox.page.PageUrls;
import io.github.shigella520.parrotbox.render.PageRenderer;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** JSON views of pages (snake_case, shared by the HTTP API and MCP) and request argument parsing. */
@Component
public class PageJson {
    private final PageUrls urls;
    private final Clock clock;

    public PageJson(PageUrls urls, Clock clock) {
        this.urls = urls;
        this.clock = clock;
    }

    public Map<String, Object> view(PageRecord page) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", page.token());
        json.put("url", urls.page(page));
        json.put("title", page.title());
        json.put("status", page.lifecycle(clock.millis()));
        json.put("ready", !page.generating());
        json.put("cover", asset(page.coverStatus(), urls.cover(page), page.coverError(), null));
        json.put("narration", asset(page.audioStatus(), urls.audio(page), page.audioError(), page.audioTruncated()));
        json.put("created_at", iso(page.createdAt()));
        json.put("expires_at", page.expiresAt() == null ? null : iso(page.expiresAt()));
        return json;
    }

    public Map<String, Object> summary(PageRecord page) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", page.token());
        json.put("url", urls.page(page));
        json.put("title", page.title());
        json.put("status", page.lifecycle(clock.millis()));
        json.put("cover", page.coverStatus().name().toLowerCase(Locale.ROOT));
        json.put("narration", page.audioStatus().name().toLowerCase(Locale.ROOT));
        json.put("created_at", iso(page.createdAt()));
        return json;
    }

    /** Admin detail: everything in {@link #view} plus content and bookkeeping. */
    public Map<String, Object> adminView(PageRecord page, String clientName) {
        Map<String, Object> json = view(page);
        json.put("subtitle", page.subtitle());
        json.put("description", PageRenderer.description(page));
        json.put("markdown", page.markdown());
        json.put("source_name", page.sourceName());
        json.put("source_url", page.sourceUrl());
        json.put("image_style", page.imageStyle());
        json.put("client_id", page.clientId());
        json.put("client_name", clientName);
        json.put("view_count", page.viewCount());
        json.put("updated_at", iso(page.updatedAt()));
        json.put("revoked_at", page.revokedAt() == null ? null : iso(page.revokedAt()));
        return json;
    }

    private static Map<String, Object> asset(AssetStatus status, String url, String error, Boolean truncated) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("status", status.name().toLowerCase(Locale.ROOT));
        if (url != null) {
            json.put("url", url);
        }
        if (error != null && status != AssetStatus.READY && !status.inProgress()) {
            json.put(status == AssetStatus.SKIPPED ? "reason" : "error", error);
        }
        if (Boolean.TRUE.equals(truncated)) {
            json.put("truncated", true);
        }
        return json;
    }

    private static String iso(long millis) {
        return Instant.ofEpochMilli(millis).toString();
    }

    private static final Set<String> CREATE_FIELDS = Set.of("title", "markdown", "subtitle", "source_name",
            "source_url", "image_style", "cover", "narration", "expires_in_days", "wait_seconds");

    public static PageService.CreatePageRequest createRequest(Map<String, Object> args) {
        rejectUnknown(args, CREATE_FIELDS);
        return new PageService.CreatePageRequest(
                string(args, "title"),
                string(args, "markdown"),
                string(args, "subtitle"),
                string(args, "source_name"),
                string(args, "source_url"),
                string(args, "image_style"),
                bool(args, "cover"),
                bool(args, "narration"),
                integer(args, "expires_in_days"));
    }

    public static void rejectUnknown(Map<String, Object> args, Set<String> allowed) {
        List<String> unknown = args.keySet().stream().filter(key -> !allowed.contains(key)).sorted().toList();
        if (!unknown.isEmpty()) {
            throw new IllegalArgumentException("Unknown field(s): " + String.join(", ", unknown) + ".");
        }
    }

    public static String string(Map<String, Object> args, String name) {
        Object value = args.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException(name + " must be a string.");
        }
        return text;
    }

    public static Boolean bool(Map<String, Object> args, String name) {
        Object value = args.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof Boolean flag)) {
            throw new IllegalArgumentException(name + " must be true or false.");
        }
        return flag;
    }

    public static Integer integer(Map<String, Object> args, String name) {
        Object value = args.get(name);
        if (value == null) {
            return null;
        }
        if (value instanceof Number number && number.doubleValue() == Math.rint(number.doubleValue())
                && Math.abs(number.doubleValue()) < Integer.MAX_VALUE) {
            return number.intValue();
        }
        throw new IllegalArgumentException(name + " must be an integer.");
    }
}
