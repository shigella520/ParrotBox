package io.github.shigella520.parrotbox.web;

import io.github.shigella520.parrotbox.page.PageService;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** MCP tool definitions. Descriptions are written for the calling model. */
final class McpTools {
    private McpTools() {
    }

    static final String INSTRUCTIONS = """
            ParrotBox 把一段 Markdown 文字变成一个公开的分享网页：自动配一张封面图、生成朗读音频，并返回链接。
            封面和朗读在后台生成，通常需要几十秒到两分钟；链接创建后立刻可以打开，页面会在生成完成后自动补上封面和音频。
            聊天软件在链接发出的那一刻抓取预览图，所以想让预览卡片带封面，应先等封面完成（wait_seconds）再发链接。
            内容会公开给拿到链接的任何人；不要放入密码、密钥、手机号等敏感信息。""";

    static List<Map<String, Object>> definitions() {
        return List.of(create(), get(), list(), regenerate(), revoke());
    }

    private static Map<String, Object> create() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("title", string("页面标题，也用作链接预览卡片的标题。", PageService.MAX_TITLE));
        properties.put("markdown", string("正文 Markdown。支持标题、列表、引用、表格、粗体、链接和代码块；不支持图片和 HTML。", PageService.MAX_MARKDOWN));
        properties.put("subtitle", string("可选。一两句话的副标题，显示在标题下，也用作预览卡片的描述。不填时取正文开头。", PageService.MAX_SUBTITLE));
        properties.put("source_name", string("可选。来源名称，例如群名或栏目名，显示在标题上方。", PageService.MAX_SOURCE_NAME));
        properties.put("source_url", string("可选。来源链接，必须是 http(s) 地址。", PageService.MAX_SOURCE_URL));
        properties.put("image_style", string("可选。本篇封面的额外画面要求，例如“温暖的水彩风”。不填时使用服务端默认风格。", PageService.MAX_IMAGE_STYLE));
        properties.put("cover", bool("是否生成封面图，默认 true。"));
        properties.put("narration", bool("是否生成朗读音频，默认 true。"));
        properties.put("expires_in_days", integer("可选。链接有效天数，0 表示永久；不填时使用服务端默认值。", 0, 3650));
        properties.put("wait_seconds", integer("可选。最多等待封面和朗读生成完成的秒数，默认 0（立即返回）。必须小于本次工具调用的超时时间。", 0, PageService.MAX_WAIT_SECONDS));
        return tool("create_share_page",
                "创建一个公开分享页并返回链接（url）。封面和朗读在后台生成；返回结果里 cover.status、narration.status 为 pending/generating 表示还在生成，ready 表示完成，failed 表示失败（不影响页面本身）。",
                properties, List.of("title", "markdown"));
    }

    private static Map<String, Object> get() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("id", string("页面 id，或完整的分享链接。", 300));
        properties.put("wait_seconds", integer("可选。最多等待生成完成的秒数，默认 0。必须小于本次工具调用的超时时间。", 0, PageService.MAX_WAIT_SECONDS));
        return readOnly(tool("get_share_page", "查询分享页的状态，包括封面和朗读是否生成完成。可设置 wait_seconds 等待生成完成。",
                properties, List.of("id")));
    }

    private static Map<String, Object> list() {
        Map<String, Object> properties = new LinkedHashMap<>();
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("type", "string");
        status.put("enum", List.of("active", "revoked", "expired"));
        status.put("description", "可选。按状态筛选。");
        properties.put("status", status);
        properties.put("limit", integer("可选。返回条数，默认 10。", 1, 50));
        return readOnly(tool("list_share_pages", "列出由当前调用方创建的分享页，按创建时间倒序。", properties, List.of()));
    }

    private static Map<String, Object> regenerate() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("id", string("页面 id，或完整的分享链接。", 300));
        properties.put("cover", bool("是否重新生成封面，默认 true。"));
        properties.put("narration", bool("是否重新生成朗读，默认 true。"));
        return orderedInChat(tool("regenerate_share_page",
                "重新生成分享页的封面和/或朗读（每次都会调用计费接口）。链接不变；新的生成完成前继续显示旧的。只在用户明确要求重做时使用。",
                properties, List.of("id")));
    }

    private static Map<String, Object> revoke() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("id", string("页面 id，或完整的分享链接。", 300));
        return orderedInChat(tool("revoke_share_page", "撤下分享页：链接立即失效，打开会显示页面不存在。只在用户明确要求撤下时使用。",
                properties, List.of("id")));
    }

    private static Map<String, Object> tool(String name, String description, Map<String, Object> properties,
                                            List<String> required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        if (!required.isEmpty()) {
            schema.put("required", required);
        }
        schema.put("additionalProperties", false);
        Map<String, Object> tool = new LinkedHashMap<>();
        tool.put("name", name);
        tool.put("description", description);
        tool.put("inputSchema", schema);
        return tool;
    }

    /** MCP standard annotation: the tool only reads state, so callers may run it in parallel. */
    private static Map<String, Object> readOnly(Map<String, Object> tool) {
        tool.put("annotations", Map.of("readOnlyHint", true));
        return tool;
    }

    /**
     * BubblePilot ordering: the tool changes an existing page, so it waits until earlier requests in the same
     * chat have finished. create_share_page needs neither marker because it only ever creates a new page.
     */
    private static Map<String, Object> orderedInChat(Map<String, Object> tool) {
        tool.put("_meta", Map.of("bubblepilot/ordering", "chat"));
        return tool;
    }

    private static Map<String, Object> string(String description, int maxLength) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "string");
        schema.put("maxLength", maxLength);
        schema.put("description", description);
        return schema;
    }

    private static Map<String, Object> bool(String description) {
        return new LinkedHashMap<>(Map.of("type", "boolean", "description", description));
    }

    private static Map<String, Object> integer(String description, int min, int max) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "integer");
        schema.put("minimum", min);
        schema.put("maximum", max);
        schema.put("description", description);
        return schema;
    }
}
