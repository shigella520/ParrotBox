package io.github.shigella520.parrotbox.settings;

import java.util.Locale;
import java.util.Set;

/** Cover image provider settings (OpenAI Images compatible). */
public record ImageSettings(
        boolean enabled,
        String baseUrl,
        String endpointPath,
        String apiKey,
        String model,
        String imageSize,
        String quality,
        String outputFormat,
        String stylePrompt,
        String promptTemplate,
        int requestTimeoutSeconds
) {
    public static final Set<String> SIZES = Set.of("auto", "1024x1024", "1536x1024", "1024x1536");
    public static final String DEFAULT_ENDPOINT = "/v1/images/generations";
    public static final String DEFAULT_STYLE = "现代杂志封面风格的插画，构图简洁、主体明确，色彩明快但不刺眼，有质感，适合作为文章题图。";
    public static final String DEFAULT_TEMPLATE = """
            请为下面这篇内容生成一张横版封面图，用于社交平台的链接预览卡片。

            标题：
            {{title}}

            副标题：
            {{subtitle}}

            正文摘要：
            {{excerpt}}

            风格要求：
            {{style}}

            画面要求：
            - 横版构图，主体居中，四周留有余量，裁成 1200×630 后仍然完整。
            - 用画面表现内容的主题和氛围，不要做成 UI 截图或信息图。
            - 不要包含文字、小字、错误文字、二维码或水印。
            - 不要出现真实人物的肖像或个人信息。
            """.strip();

    public static ImageSettings defaults() {
        return new ImageSettings(false, "", DEFAULT_ENDPOINT, "", "", "1536x1024", "auto", "png",
                DEFAULT_STYLE, DEFAULT_TEMPLATE, 300);
    }

    public ImageSettings normalized(ImageSettings previous) {
        String size = Text.orDefault(imageSize, "1536x1024").toLowerCase(Locale.ROOT);
        if (!SIZES.contains(size)) {
            throw new IllegalArgumentException("Image size must be one of auto, 1024x1024, 1536x1024, 1024x1536.");
        }
        String format = Text.orDefault(outputFormat, "png").toLowerCase(Locale.ROOT);
        if ("jpeg".equals(format)) {
            format = "jpg";
        }
        if (!format.equals("png") && !format.equals("jpg")) {
            throw new IllegalArgumentException("Image output format must be png or jpg.");
        }
        if (requestTimeoutSeconds < 10 || requestTimeoutSeconds > 1800) {
            throw new IllegalArgumentException("Image request timeout must be between 10 and 1800 seconds.");
        }
        String key = Text.isBlank(apiKey) && previous != null ? previous.apiKey() : Text.strip(apiKey);
        return new ImageSettings(
                enabled,
                Text.strip(baseUrl),
                Text.path(endpointPath, DEFAULT_ENDPOINT),
                key,
                Text.strip(model),
                size,
                Text.orDefault(quality, "auto"),
                format,
                Text.orDefault(stylePrompt, DEFAULT_STYLE),
                Text.orDefault(promptTemplate, DEFAULT_TEMPLATE),
                requestTimeoutSeconds
        );
    }

    /** Returns a message describing why generation cannot run, or null when ready. */
    public String readinessProblem() {
        if (!enabled) {
            return "Cover generation is disabled.";
        }
        if (Text.isBlank(baseUrl)) {
            return "Image provider base URL is not configured.";
        }
        if (Text.isBlank(apiKey)) {
            return "Image provider API key is not configured.";
        }
        if (Text.isBlank(model)) {
            return "Image provider model is not configured.";
        }
        return null;
    }

    public ImageSettings withApiKey(String key) {
        return new ImageSettings(enabled, baseUrl, endpointPath, key, model, imageSize, quality, outputFormat,
                stylePrompt, promptTemplate, requestTimeoutSeconds);
    }
}
