package io.github.shigella520.parrotbox.render;

import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A parsed HTML template. {@code {{name}}} is always escaped; {@code {{{name}}}} inserts trusted HTML and is only
 * allowed for names declared trusted. Substitution is one pass over the parsed segments, so placeholder-like
 * text inside values is never expanded.
 */
final class Template {
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\{(\\w+)}}}|\\{\\{(\\w+)}}");

    private final List<Segment> segments;

    private Template(List<Segment> segments) {
        this.segments = segments;
    }

    static Template load(String path, Set<String> trusted) {
        String source = readText(path);
        List<Segment> segments = new ArrayList<>();
        Matcher matcher = PLACEHOLDER.matcher(source);
        int position = 0;
        while (matcher.find()) {
            segments.add(new Segment(source.substring(position, matcher.start()), null, false));
            boolean raw = matcher.group(1) != null;
            String name = raw ? matcher.group(1) : matcher.group(2);
            if (raw && !trusted.contains(name)) {
                throw new IllegalStateException("Template placeholder " + name + " must be escaped.");
            }
            segments.add(new Segment(null, name, raw));
            position = matcher.end();
        }
        segments.add(new Segment(source.substring(position), null, false));
        return new Template(List.copyOf(segments));
    }

    String render(Map<String, String> values) {
        StringBuilder html = new StringBuilder(16 * 1024);
        for (Segment segment : segments) {
            if (segment.name() == null) {
                html.append(segment.text());
                continue;
            }
            if (!values.containsKey(segment.name())) {
                throw new IllegalStateException("No value for template placeholder " + segment.name());
            }
            String value = values.get(segment.name());
            html.append(segment.raw() ? (value == null ? "" : value) : MarkdownRenderer.escape(value));
        }
        return html.toString();
    }

    static byte[] readBytes(String path) {
        try (InputStream input = new ClassPathResource(path).getInputStream()) {
            return input.readAllBytes();
        } catch (IOException exception) {
            throw new UncheckedIOException("Cannot read classpath resource " + path, exception);
        }
    }

    static String readText(String path) {
        return new String(readBytes(path), StandardCharsets.UTF_8);
    }

    /** Appends a short content hash query parameter so CDN and browser caches never serve stale static assets. */
    static String versioned(String path) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(readBytes("static" + path));
            return path + "?v=" + HexFormat.of().formatHex(digest).substring(0, 12);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private record Segment(String text, String name, boolean raw) {
    }
}
