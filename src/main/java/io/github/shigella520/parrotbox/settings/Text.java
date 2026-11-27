package io.github.shigella520.parrotbox.settings;

/** Small string helpers shared by settings and request validation. */
public final class Text {
    private Text() {
    }

    public static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    public static String strip(String value) {
        return value == null ? "" : value.strip();
    }

    public static String orDefault(String value, String fallback) {
        return isBlank(value) ? fallback : value.strip();
    }

    public static String path(String value, String fallback) {
        String path = orDefault(value, fallback);
        return path.startsWith("/") ? path : "/" + path;
    }

    /** Null when blank, otherwise stripped. */
    public static String optional(String value) {
        return isBlank(value) ? null : value.strip();
    }

    public static String stripTrailingSlashes(String value) {
        String result = strip(value);
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }

    /** Truncates to at most max code points, appending an ellipsis when cut. */
    public static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        if (value.codePointCount(0, value.length()) <= max) {
            return value;
        }
        int end = value.offsetByCodePoints(0, Math.max(0, max - 1));
        return value.substring(0, end).stripTrailing() + "…";
    }
}
