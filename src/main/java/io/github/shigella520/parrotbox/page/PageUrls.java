package io.github.shigella520.parrotbox.page;

import io.github.shigella520.parrotbox.config.ParrotBoxProperties;
import org.springframework.stereotype.Component;

/** Public URLs for pages and their assets. Asset URLs carry the version so caches never serve a stale file. */
@Component
public class PageUrls {
    private final ParrotBoxProperties properties;

    public PageUrls(ParrotBoxProperties properties) {
        this.properties = properties;
    }

    public String base() {
        return properties.publicBaseUrl();
    }

    public String page(PageRecord page) {
        return base() + "/p/" + page.token();
    }

    /** Cover URL, or null when the page has no cover file yet. */
    public String cover(PageRecord page) {
        if (page.coverKey() == null) {
            return null;
        }
        return base() + "/p/" + page.token() + "/cover." + extension(page.coverKey()) + "?v=" + page.coverVersion();
    }

    public String audio(PageRecord page) {
        if (page.audioKey() == null) {
            return null;
        }
        return base() + "/p/" + page.token() + "/audio." + extension(page.audioKey()) + "?v=" + page.audioVersion();
    }

    public String defaultCover() {
        return base() + "/default-cover.png";
    }

    public static String extension(String key) {
        int dot = key.lastIndexOf('.');
        return dot < 0 ? "" : key.substring(dot + 1);
    }

    public static String audioMediaType(String extension) {
        return "wav".equals(extension) ? "audio/wav" : "audio/mpeg";
    }
}
