package io.github.shigella520.parrotbox.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.shigella520.parrotbox.NotFoundException;
import io.github.shigella520.parrotbox.client.ApiClientService;
import io.github.shigella520.parrotbox.page.PageRecord;
import io.github.shigella520.parrotbox.page.PageService;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * MCP over Streamable HTTP, stateless: every POST carries one JSON-RPC message (or a batch) and gets a JSON
 * reply. No server-initiated messages, so GET (SSE) is not offered.
 */
@RestController
public class McpController {
    private static final Logger log = LoggerFactory.getLogger(McpController.class);
    static final List<String> PROTOCOL_VERSIONS = List.of("2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05");
    /** Keep equal to bubblepilot-plugin/plugin.json; McpProtocolTest checks it. */
    static final String SERVER_VERSION = "0.2.0";

    private final ClientAuth auth;
    private final PageService pages;
    private final PageJson json;
    private final ObjectMapper mapper;

    public McpController(ClientAuth auth, PageService pages, PageJson json, ObjectMapper mapper) {
        this.auth = auth;
        this.pages = pages;
        this.json = json;
        this.mapper = mapper;
    }

    @GetMapping("/mcp")
    public ResponseEntity<Void> stream() {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).header(HttpHeaders.ALLOW, "POST").build();
    }

    @DeleteMapping("/mcp")
    public ResponseEntity<Void> terminate() {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).header(HttpHeaders.ALLOW, "POST").build();
    }

    @PostMapping(value = "/mcp", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Object> post(@RequestBody(required = false) String body, HttpServletRequest request) {
        ApiClientService.ApiClient client = auth.resolve(request).orElse(null);
        if (client == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer realm=\"parrotbox\"")
                    .body(error(null, -32001, "A valid API key is required (Authorization: Bearer <key>)."));
        }
        JsonNode message;
        try {
            message = mapper.readTree(body == null ? "" : body);
        } catch (JsonProcessingException exception) {
            message = null;
        }
        if (message == null || message.isMissingNode() || !(message.isObject() || message.isArray())) {
            return ResponseEntity.badRequest().body(error(null, -32700, "Parse error."));
        }
        if (message.isArray()) {
            List<Object> replies = new ArrayList<>();
            for (JsonNode item : message) {
                Object reply = handle(item, client);
                if (reply != null) {
                    replies.add(reply);
                }
            }
            return replies.isEmpty() ? ResponseEntity.accepted().build() : ResponseEntity.ok(replies);
        }
        Object reply = handle(message, client);
        return reply == null ? ResponseEntity.accepted().build() : ResponseEntity.ok(reply);
    }

    /** Returns the JSON-RPC response, or null for notifications and client responses. */
    private Object handle(JsonNode message, ApiClientService.ApiClient client) {
        if (!message.isObject()) {
            return error(null, -32600, "Invalid request.");
        }
        JsonNode id = message.get("id");
        String method = message.path("method").asText(null);
        if (method == null) {
            // A response to a server request; this server never sends any.
            return null;
        }
        if (id == null || id.isNull()) {
            return null;
        }
        JsonNode params = message.path("params");
        try {
            return switch (method) {
                case "initialize" -> result(id, initialize(params));
                case "ping" -> result(id, Map.of());
                case "tools/list" -> result(id, Map.of("tools", McpTools.definitions()));
                case "tools/call" -> result(id, callTool(params, client));
                default -> error(id, -32601, "Method not found: " + method);
            };
        } catch (InvalidParams exception) {
            return error(id, -32602, exception.getMessage());
        }
    }

    private Map<String, Object> initialize(JsonNode params) {
        String requested = params.path("protocolVersion").asText("");
        String version = PROTOCOL_VERSIONS.contains(requested) ? requested : PROTOCOL_VERSIONS.get(1);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("protocolVersion", version);
        result.put("capabilities", Map.of("tools", Map.of("listChanged", false)));
        result.put("serverInfo", Map.of("name", "parrotbox", "title", "ParrotBox", "version", SERVER_VERSION));
        result.put("instructions", McpTools.INSTRUCTIONS);
        return result;
    }

    private Map<String, Object> callTool(JsonNode params, ApiClientService.ApiClient client) {
        String name = params.path("name").asText("");
        JsonNode rawArgs = params.path("arguments");
        if (!rawArgs.isMissingNode() && !rawArgs.isNull() && !rawArgs.isObject()) {
            throw new InvalidParams("arguments must be an object.");
        }
        Map<String, Object> args = rawArgs.isObject()
                ? mapper.convertValue(rawArgs, new TypeReference<LinkedHashMap<String, Object>>() {
        })
                : new LinkedHashMap<>();
        try {
            return switch (name) {
                case "create_share_page" -> {
                    PageRecord page = pages.create(PageJson.createRequest(args), client.id());
                    page = pages.awaitSettled(page.token(), client.id(), PageJson.integer(args, "wait_seconds"));
                    log.info("mcp_page_created client={} page={}", client.id(), page.id());
                    yield success(pageResult(page));
                }
                case "get_share_page" -> {
                    PageJson.rejectUnknown(args, Set.of("id", "wait_seconds"));
                    PageRecord page = pages.awaitSettled(PageService.tokenFrom(requiredId(args)), client.id(),
                            PageJson.integer(args, "wait_seconds"));
                    yield success(pageResult(page));
                }
                case "list_share_pages" -> {
                    PageJson.rejectUnknown(args, Set.of("status", "limit"));
                    Integer limit = PageJson.integer(args, "limit");
                    List<Map<String, Object>> items = pages.list(client.id(), PageJson.string(args, "status"), null,
                            limit == null ? 10 : Math.min(50, limit), 0).stream().map(json::summary).toList();
                    Map<String, Object> result = new LinkedHashMap<>();
                    result.put("pages", items);
                    result.put("total", pages.count(client.id(), PageJson.string(args, "status"), null));
                    yield success(result);
                }
                case "regenerate_share_page" -> {
                    PageJson.rejectUnknown(args, Set.of("id", "cover", "narration"));
                    boolean cover = !Boolean.FALSE.equals(PageJson.bool(args, "cover"));
                    boolean narration = !Boolean.FALSE.equals(PageJson.bool(args, "narration"));
                    yield success(pageResult(pages.regenerate(PageService.tokenFrom(requiredId(args)), client.id(), cover, narration)));
                }
                case "revoke_share_page" -> {
                    PageJson.rejectUnknown(args, Set.of("id"));
                    yield success(pageResult(pages.revoke(PageService.tokenFrom(requiredId(args)), client.id())));
                }
                default -> throw new InvalidParams("Unknown tool: " + name);
            };
        } catch (IllegalArgumentException exception) {
            return toolError("invalid_argument", exception.getMessage());
        } catch (NotFoundException exception) {
            return toolError("not_found", exception.getMessage());
        } catch (IllegalStateException exception) {
            return toolError("conflict", exception.getMessage());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return toolError("interrupted", "The request was interrupted.");
        } catch (InvalidParams exception) {
            throw exception;
        } catch (RuntimeException exception) {
            log.error("mcp_tool_failed tool={}", name, exception);
            return toolError("internal_error", "Unexpected server error.");
        }
    }

    private Map<String, Object> pageResult(PageRecord page) {
        Map<String, Object> view = json.view(page);
        if (page.revoked()) {
            view.put("note", "页面已撤下，链接不再可用。");
        } else if (page.generating()) {
            view.put("note", "链接已可打开，封面或朗读仍在生成，完成后页面会自动补上。想让聊天预览卡片带封面，可以用 get_share_page 加 wait_seconds 等封面完成后再发链接。");
        }
        return view;
    }

    private static String requiredId(Map<String, Object> args) {
        String id = PageJson.string(args, "id");
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("id is required.");
        }
        return id;
    }

    private Map<String, Object> success(Map<String, Object> structured) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("content", List.of(Map.of("type", "text", "text", text(structured))));
        result.put("structuredContent", structured);
        result.put("isError", false);
        return result;
    }

    private Map<String, Object> toolError(String code, String message) {
        Map<String, Object> structured = new LinkedHashMap<>();
        structured.put("error", code);
        structured.put("message", message);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("content", List.of(Map.of("type", "text", "text", code + ": " + message)));
        result.put("structuredContent", structured);
        result.put("isError", true);
        return result;
    }

    private String text(Object value) {
        try {
            return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private Map<String, Object> result(JsonNode id, Object result) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("jsonrpc", "2.0");
        response.put("id", id);
        response.put("result", result);
        return response;
    }

    private Map<String, Object> error(JsonNode id, int code, String message) {
        ObjectNode error = mapper.createObjectNode();
        error.put("code", code);
        error.put("message", message);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("jsonrpc", "2.0");
        response.put("id", id);
        response.put("error", error);
        return response;
    }

    private static final class InvalidParams extends RuntimeException {
        InvalidParams(String message) {
            super(message);
        }
    }
}
