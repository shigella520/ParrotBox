package io.github.shigella520.parrotbox;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Files;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class McpProtocolTest {
    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws Exception {
        String data = Files.createTempDirectory("parrotbox-mcp").toString();
        registry.add("parrotbox.data-dir", () -> data);
        registry.add("parrotbox.base-url", () -> ParrotBoxFlowTest.PUBLIC_BASE);
        registry.add("parrotbox.admin-password", () -> "mcp-test-password");
        registry.add("parrotbox.admin-cookie-secure", () -> "false");
    }

    @LocalServerPort
    int port;

    TestClient mcp;

    @BeforeEach
    void setUp() throws Exception {
        TestClient admin = new TestClient(port);
        admin.post("/api/admin/login", Map.of("password", "mcp-test-password"));
        mcp = admin.withKey(admin.post("/api/admin/clients", Map.of("name", "mcp")).json().path("key").asText());
    }

    @Test
    void handshakeListsToolsAndAcknowledgesNotifications() throws Exception {
        JsonNode init = rpc(1, "initialize", Map.of("protocolVersion", "2025-06-18", "capabilities", Map.of(),
                "clientInfo", Map.of("name", "test", "version", "1")));
        assertThat(init.path("result").path("protocolVersion").asText()).isEqualTo("2025-06-18");
        assertThat(init.path("result").path("capabilities").has("tools")).isTrue();
        assertThat(init.path("result").path("serverInfo").path("name").asText()).isEqualTo("parrotbox");

        TestClient.Response notification = mcp.post("/mcp", Map.of("jsonrpc", "2.0", "method", "notifications/initialized"));
        assertThat(notification.status()).isEqualTo(202);

        JsonNode tools = rpc(2, "tools/list", Map.of()).path("result").path("tools");
        assertThat(tools.findValuesAsText("name")).containsExactly("create_share_page", "get_share_page",
                "list_share_pages", "regenerate_share_page", "revoke_share_page");
        JsonNode create = tools.get(0).path("inputSchema");
        assertThat(create.path("required").toString()).isEqualTo("[\"title\",\"markdown\"]");
        assertThat(create.path("additionalProperties").asBoolean(true)).isFalse();

        // Unknown protocol versions fall back to one this server supports.
        assertThat(rpc(3, "initialize", Map.of("protocolVersion", "1999-01-01")).path("result").path("protocolVersion").asText())
                .isEqualTo("2025-06-18");
        assertThat(rpc(4, "nope", Map.of()).path("error").path("code").asInt()).isEqualTo(-32601);
        assertThat(mcp.get("/mcp").status()).isEqualTo(405);
    }

    @Test
    void serverVersionMatchesTheBubblePilotPluginPackage() throws Exception {
        JsonNode plugin = TestClient.MAPPER.readTree(java.nio.file.Path.of("bubblepilot-plugin", "plugin.json").toFile());
        JsonNode init = rpc(1, "initialize", Map.of("protocolVersion", "2025-06-18"));
        assertThat(init.path("result").path("serverInfo").path("version").asText())
                .isEqualTo(plugin.path("version").asText())
                .isEqualTo("0.2.0");
    }

    @Test
    void toolsDeclareReadOnlyAndChatOrderingForBubblePilot() throws Exception {
        JsonNode tools = rpc(2, "tools/list", Map.of()).path("result").path("tools");
        Map<String, JsonNode> byName = new java.util.HashMap<>();
        tools.forEach(tool -> byName.put(tool.path("name").asText(), tool));

        for (String name : List.of("revoke_share_page", "regenerate_share_page")) {
            JsonNode tool = byName.get(name);
            assertThat(tool.path("_meta").path("bubblepilot/ordering").asText()).as(name).isEqualTo("chat");
            assertThat(tool.has("annotations")).as(name).isFalse();
        }
        for (String name : List.of("get_share_page", "list_share_pages")) {
            JsonNode tool = byName.get(name);
            assertThat(tool.path("annotations").path("readOnlyHint").isBoolean()).as(name).isTrue();
            assertThat(tool.path("annotations").path("readOnlyHint").asBoolean()).as(name).isTrue();
            assertThat(tool.has("_meta")).as(name).isFalse();
        }
        // Creating always makes a new, independent page: no ordering, not read-only.
        JsonNode create = byName.get("create_share_page");
        assertThat(create.has("_meta")).isFalse();
        assertThat(create.has("annotations")).isFalse();
        // The markers sit at the top level of the tool object, beside name, description and inputSchema.
        assertThat(byName.get("revoke_share_page").path("inputSchema").has("_meta")).isFalse();
        assertThat(byName.get("get_share_page").path("inputSchema").has("annotations")).isFalse();
    }

    @Test
    void toolsCreateFindAndRevokePages() throws Exception {
        JsonNode created = call("create_share_page", Map.of("title", "MCP 页", "markdown", "正文"));
        assertThat(created.path("isError").asBoolean()).isFalse();
        JsonNode page = created.path("structuredContent");
        String url = page.path("url").asText();
        assertThat(url).startsWith(ParrotBoxFlowTest.PUBLIC_BASE + "/p/");
        // Providers are not configured in this context, so both assets are skipped with a reason.
        assertThat(page.path("cover").path("status").asText()).isEqualTo("skipped");
        assertThat(created.path("content").path(0).path("text").asText()).contains(url);

        // A full share URL is accepted as the id.
        JsonNode found = call("get_share_page", Map.of("id", url)).path("structuredContent");
        assertThat(found.path("id").asText()).isEqualTo(page.path("id").asText());
        assertThat(call("list_share_pages", Map.of()).path("structuredContent").path("total").asInt()).isEqualTo(1);

        JsonNode revoked = call("revoke_share_page", Map.of("id", page.path("id").asText())).path("structuredContent");
        assertThat(revoked.path("status").asText()).isEqualTo("revoked");
    }

    @Test
    void toolErrorsAreReportedAsToolResults() throws Exception {
        JsonNode invalid = call("create_share_page", Map.of("title", "缺正文"));
        assertThat(invalid.path("isError").asBoolean()).isTrue();
        assertThat(invalid.path("structuredContent").path("error").asText()).isEqualTo("invalid_argument");
        assertThat(invalid.path("structuredContent").path("message").asText()).isEqualTo("markdown is required.");

        JsonNode missing = call("get_share_page", Map.of("id", "AAAAAAAAAAAAAAAAAAAAAA"));
        assertThat(missing.path("structuredContent").path("error").asText()).isEqualTo("not_found");

        JsonNode unknown = rpc(9, "tools/call", Map.of("name", "no_such_tool", "arguments", Map.of()));
        assertThat(unknown.path("error").path("code").asInt()).isEqualTo(-32602);
    }

    @Test
    void requiresValidKey() throws Exception {
        TestClient anonymous = new TestClient(port);
        TestClient.Response response = anonymous.post("/mcp", Map.of("jsonrpc", "2.0", "id", 1, "method", "tools/list"));
        assertThat(response.status()).isEqualTo(401);
        assertThat(response.header("WWW-Authenticate")).startsWith("Bearer");
        assertThat(anonymous.withKey("pb_wrong").post("/mcp", Map.of("jsonrpc", "2.0", "id", 1, "method", "ping")).status()).isEqualTo(401);
    }

    @Test
    void supportsBatchesAndRejectsMalformedJson() throws Exception {
        TestClient.Response batch = mcp.post("/mcp", List.of(
                Map.of("jsonrpc", "2.0", "id", 1, "method", "ping"),
                Map.of("jsonrpc", "2.0", "method", "notifications/initialized")));
        assertThat(batch.json().size()).isEqualTo(1);
        TestClient.Response malformed = mcp.post("/mcp", "{not json");
        assertThat(malformed.status()).isEqualTo(400);
        assertThat(malformed.json().path("error").path("code").asInt()).isEqualTo(-32700);
    }

    private JsonNode call(String tool, Map<String, Object> arguments) throws Exception {
        JsonNode response = rpc(7, "tools/call", Map.of("name", tool, "arguments", arguments));
        assertThat(response.has("error")).as(response.toString()).isFalse();
        return response.path("result");
    }

    private JsonNode rpc(int id, String method, Map<String, Object> params) throws Exception {
        TestClient.Response response = mcp.post("/mcp", Map.of("jsonrpc", "2.0", "id", id, "method", method, "params", params));
        assertThat(response.status()).isEqualTo(200);
        JsonNode json = response.json();
        assertThat(json.path("jsonrpc").asText()).isEqualTo("2.0");
        assertThat(json.path("id").asInt()).isEqualTo(id);
        return json;
    }
}
