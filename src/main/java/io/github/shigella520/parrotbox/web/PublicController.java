package io.github.shigella520.parrotbox.web;

import io.github.shigella520.parrotbox.NotFoundException;
import io.github.shigella520.parrotbox.generation.AssetStorage;
import io.github.shigella520.parrotbox.page.PageRecord;
import io.github.shigella520.parrotbox.page.PageService;
import io.github.shigella520.parrotbox.page.PageUrls;
import io.github.shigella520.parrotbox.render.DefaultCover;
import io.github.shigella520.parrotbox.render.HomeRenderer;
import io.github.shigella520.parrotbox.render.PageRenderer;
import io.github.shigella520.parrotbox.stats.StatsService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/** Public share pages and their assets. Revoked or unknown pages return 404, expired ones 410. */
@RestController
public class PublicController {
    private static final MediaType HTML = MediaType.parseMediaType("text/html;charset=UTF-8");

    private final PageService pages;
    private final PageRenderer renderer;
    private final PageUrls urls;
    private final AssetStorage storage;
    private final DefaultCover defaultCover;
    private final HomeRenderer homeRenderer;
    private final StatsService stats;
    private final Clock clock;
    private final String contentSecurityPolicy;

    public PublicController(PageService pages, PageRenderer renderer, PageUrls urls, AssetStorage storage,
                            DefaultCover defaultCover, HomeRenderer homeRenderer, StatsService stats, Clock clock) {
        this.pages = pages;
        this.renderer = renderer;
        this.urls = urls;
        this.storage = storage;
        this.defaultCover = defaultCover;
        this.homeRenderer = homeRenderer;
        this.stats = stats;
        this.clock = clock;
        String origin = origin(urls.base());
        this.contentSecurityPolicy = "default-src 'none'; script-src 'self'; style-src 'self'; "
                + "img-src 'self' data: " + origin + "; media-src 'self' " + origin + "; connect-src 'self'; "
                + "manifest-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'";
    }

    @GetMapping("/p/{token}")
    public ResponseEntity<String> page(@PathVariable String token, HttpServletRequest request) {
        PageRecord page;
        try {
            page = pages.get(token, null);
        } catch (NotFoundException exception) {
            return notice(HttpStatus.NOT_FOUND, "页面不存在", "这个分享链接不存在，或者已经被撤下。");
        }
        if (page.revoked()) {
            return notice(HttpStatus.NOT_FOUND, "页面不存在", "这个分享链接不存在，或者已经被撤下。");
        }
        if (page.expired(clock.millis())) {
            return notice(HttpStatus.GONE, "链接已过期", "这个分享链接已经过了有效期。");
        }
        if (!"HEAD".equalsIgnoreCase(request.getMethod())) {
            pages.recordView(page);
        }
        return ResponseEntity.ok()
                .contentType(HTML)
                .cacheControl(CacheControl.noCache())
                .header("X-Robots-Tag", "noindex, nofollow, noarchive")
                .header("Content-Security-Policy", contentSecurityPolicy)
                .header("X-Content-Type-Options", "nosniff")
                .header("Referrer-Policy", "strict-origin-when-cross-origin")
                .body(renderer.render(page));
    }

    /** Lets an open page pick up the cover and narration once they finish. */
    @GetMapping("/p/{token}/status")
    public ResponseEntity<Map<String, Object>> status(@PathVariable String token) {
        PageRecord page = visible(token);
        Map<String, Object> cover = new LinkedHashMap<>();
        cover.put("pending", page.coverStatus().inProgress());
        cover.put("url", urls.cover(page));
        Map<String, Object> audio = new LinkedHashMap<>();
        audio.put("pending", page.audioStatus().inProgress());
        audio.put("url", urls.audio(page));
        if (page.audioKey() != null) {
            audio.put("type", PageUrls.audioMediaType(PageUrls.extension(page.audioKey())));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("cover", cover);
        body.put("audio", audio);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Robots-Tag", "noindex").body(body);
    }

    @GetMapping("/p/{token}/cover.{ext}")
    public ResponseEntity<Resource> cover(@PathVariable String token, @PathVariable String ext) {
        PageRecord page = visible(token);
        if (page.coverKey() == null || !PageUrls.extension(page.coverKey()).equals(ext)) {
            throw new NotFoundException("Cover was not found.");
        }
        Path path = storage.existing(page.coverKey()).orElseThrow(() -> new NotFoundException("Cover was not found."));
        MediaType type = "jpg".equals(ext) ? MediaType.IMAGE_JPEG : MediaType.IMAGE_PNG;
        return asset(path, type);
    }

    @GetMapping("/p/{token}/audio.{ext}")
    public ResponseEntity<Resource> audio(@PathVariable String token, @PathVariable String ext) {
        PageRecord page = visible(token);
        if (page.audioKey() == null || !PageUrls.extension(page.audioKey()).equals(ext)) {
            throw new NotFoundException("Audio was not found.");
        }
        Path path = storage.existing(page.audioKey()).orElseThrow(() -> new NotFoundException("Audio was not found."));
        return asset(path, MediaType.parseMediaType(PageUrls.audioMediaType(ext)));
    }

    @GetMapping("/default-cover.png")
    public ResponseEntity<byte[]> defaultCover() {
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_PNG)
                .cacheControl(CacheControl.maxAge(Duration.ofDays(1)).cachePublic())
                .body(defaultCover.png());
    }

    @GetMapping(value = "/robots.txt", produces = MediaType.TEXT_PLAIN_VALUE)
    public String robots() {
        return "User-agent: *\nDisallow: /\n";
    }

    @GetMapping(value = "/healthz", produces = MediaType.TEXT_PLAIN_VALUE)
    public String health() {
        return "ok";
    }

    @GetMapping("/")
    public ResponseEntity<String> home() {
        return ResponseEntity.ok()
                .contentType(HTML)
                .cacheControl(CacheControl.noCache())
                .header("Content-Security-Policy", contentSecurityPolicy)
                .header("X-Content-Type-Options", "nosniff")
                .header("Referrer-Policy", "strict-origin-when-cross-origin")
                .body(homeRenderer.render(stats.stats()));
    }

    @org.springframework.web.bind.annotation.ExceptionHandler(NotFoundException.class)
    public ResponseEntity<String> missing(NotFoundException exception) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).contentType(MediaType.TEXT_PLAIN).body("Not found");
    }

    private PageRecord visible(String token) {
        PageRecord page = pages.get(token, null);
        if (!page.publiclyVisible(clock.millis())) {
            throw new NotFoundException("Page was not found.");
        }
        return page;
    }

    private ResponseEntity<Resource> asset(Path path, MediaType type) {
        return ResponseEntity.ok()
                .contentType(type)
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(10)))
                .header("X-Robots-Tag", "noindex")
                .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                .body(new FileSystemResource(path));
    }

    private ResponseEntity<String> notice(HttpStatus status, String heading, String message) {
        return ResponseEntity.status(status)
                .contentType(HTML)
                .cacheControl(CacheControl.noCache())
                .header("X-Robots-Tag", "noindex, nofollow")
                .header("Content-Security-Policy", contentSecurityPolicy)
                .body(renderer.notice(heading, message));
    }

    private static String origin(String base) {
        try {
            URI uri = URI.create(base);
            if (uri.getScheme() == null || uri.getHost() == null) {
                return "";
            }
            return uri.getScheme() + "://" + uri.getHost() + (uri.getPort() > 0 ? ":" + uri.getPort() : "");
        } catch (IllegalArgumentException exception) {
            return "";
        }
    }
}
