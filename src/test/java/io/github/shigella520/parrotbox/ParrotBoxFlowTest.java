package io.github.shigella520.parrotbox;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ParrotBoxFlowTest {
    static final String PUBLIC_BASE = "https://parrotbox.test";
    static final String PASSWORD = "test-admin-password";
    static final Path DATA;
    static final FakeUpstream UPSTREAM;

    static {
        try {
            DATA = Files.createTempDirectory("parrotbox-test");
            UPSTREAM = new FakeUpstream();
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("parrotbox.data-dir", DATA::toString);
        registry.add("parrotbox.base-url", () -> PUBLIC_BASE);
        registry.add("parrotbox.admin-password", () -> PASSWORD);
        registry.add("parrotbox.admin-cookie-secure", () -> "false");
    }

    @AfterAll
    static void stop() {
        UPSTREAM.close();
    }

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    TestClient admin;

    @BeforeEach
    void setUp() throws Exception {
        UPSTREAM.imageStatus = 200;
        UPSTREAM.audioStatus = 200;
        UPSTREAM.imageGate = null;
        admin = new TestClient(port);
        assertThat(admin.post("/api/admin/login", Map.of("password", PASSWORD)).status()).isEqualTo(200);
        configure(true, openAiAudio(true));
    }

    @Test
    void createsPageServesCoverAndNarration() throws Exception {
        TestClient caller = newCaller("flow");
        int imageCalls = UPSTREAM.imageRequests.size();
        int audioCalls = UPSTREAM.audioRequests.size();
        TestClient.Response created = caller.post("/api/v1/pages", Map.of(
                "title", "本周群聊 <b>周报</b>",
                "subtitle", "十一月第四周",
                "markdown", "## 要点\n\n- **牛腩** 讨论了 12 次\n- 见 [文档](https://docs.example/a)\n",
                "source_name", "家庭群",
                "wait_seconds", 20));
        assertThat(created.status()).isEqualTo(201);
        JsonNode page = created.json();
        assertThat(page.path("ready").asBoolean()).isTrue();
        assertThat(page.path("cover").path("status").asText()).isEqualTo("ready");
        assertThat(page.path("narration").path("status").asText()).isEqualTo("ready");
        assertThat(page.path("url").asText()).startsWith(PUBLIC_BASE + "/p/");

        // Exactly one call to each provider, with the content but no Markdown markup in the narration.
        assertThat(UPSTREAM.imageRequests).hasSize(imageCalls + 1);
        assertThat(UPSTREAM.imageRequests.get(imageCalls).path("prompt").asText()).contains("本周群聊 <b>周报</b>", "牛腩");
        String narration = UPSTREAM.audioRequests.get(audioCalls).path("input").asText();
        assertThat(narration).startsWith("本周群聊 <b>周报</b>。\n十一月第四周。").contains("牛腩 讨论了 12 次").doesNotContain("**", "](");

        TestClient.Response html = admin.get(admin.local(page.path("url").asText()));
        assertThat(html.status()).isEqualTo(200);
        assertThat(html.header("X-Robots-Tag")).contains("noindex");
        String coverUrl = page.path("cover").path("url").asText();
        assertThat(html.text())
                .contains("<meta property=\"og:image\" content=\"" + coverUrl.replace("&", "&amp;") + "\">")
                .contains("<meta property=\"og:image:width\" content=\"1536\">")
                .contains("<meta property=\"og:image:height\" content=\"1024\">")
                .contains("width=\"1536\" height=\"1024\"")
                .contains("本周群聊 &lt;b&gt;周报&lt;/b&gt;")
                .doesNotContain("<b>周报</b>")
                .contains("<strong>牛腩</strong>")
                .contains("og:audio");

        TestClient.Response cover = admin.get(admin.local(coverUrl));
        assertThat(cover.status()).isEqualTo(200);
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(cover.bytes()));
        // Stored at the provider's size, not cropped: iMessage previews show the full image.
        assertThat(image.getWidth()).isEqualTo(1536);
        assertThat(image.getHeight()).isEqualTo(1024);

        // Range requests are needed for seeking and for Safari audio playback.
        TestClient.Response partial = admin.get(admin.local(page.path("narration").path("url").asText()), Map.of("Range", "bytes=0-3"));
        assertThat(partial.status()).isEqualTo(206);
        assertThat(partial.bytes()).containsExactly('I', 'D', '3', 4);
        assertThat(partial.header("Content-Type")).isEqualTo("audio/mpeg");
    }

    @Test
    void callersOnlySeeTheirOwnPagesAndRevokeTakesEffect() throws Exception {
        TestClient owner = newCaller("owner");
        TestClient other = newCaller("other");
        JsonNode page = owner.post("/api/v1/pages", Map.of("title", "私有", "markdown", "正文", "cover", false, "narration", false)).json();
        String id = page.path("id").asText();
        assertThat(page.path("cover").path("status").asText()).isEqualTo("skipped");

        assertThat(other.get("/api/v1/pages/" + id).status()).isEqualTo(404);
        assertThat(other.post("/api/v1/pages/" + id + "/revoke", Map.of()).status()).isEqualTo(404);
        assertThat(other.get("/api/v1/pages").json().path("total").asLong()).isZero();
        assertThat(new TestClient(port).get("/api/v1/pages").status()).isEqualTo(401);

        assertThat(owner.post("/api/v1/pages/" + id + "/revoke", Map.of()).json().path("status").asText()).isEqualTo("revoked");
        assertThat(admin.get("/p/" + id).status()).isEqualTo(404);
        assertThat(admin.post("/api/admin/pages/" + id + "/restore", Map.of()).status()).isEqualTo(200);
        assertThat(admin.get("/p/" + id).status()).isEqualTo(200);
    }

    @Test
    void regenerationKeepsOldCoverUntilNewOneIsReady() throws Exception {
        TestClient caller = newCaller("regen");
        JsonNode first = caller.post("/api/v1/pages", Map.of("title", "重做", "markdown", "内容", "narration", false, "wait_seconds", 20)).json();
        String id = first.path("id").asText();
        String oldUrl = first.path("cover").path("url").asText();
        Path oldFile = coverFile(id);
        assertThat(oldFile).exists();

        CountDownLatch gate = new CountDownLatch(1);
        UPSTREAM.imageGate = gate;
        JsonNode running = caller.post("/api/v1/pages/" + id + "/regenerate", Map.of("narration", false)).json();
        assertThat(running.path("cover").path("status").asText()).isIn("pending", "generating");
        // While the new cover is generating, the old one is still served.
        assertThat(running.path("cover").path("url").asText()).isEqualTo(oldUrl);
        assertThat(admin.get(admin.local(oldUrl)).status()).isEqualTo(200);
        gate.countDown();

        JsonNode done = caller.get("/api/v1/pages/" + id + "?wait_seconds=20").json();
        assertThat(done.path("cover").path("status").asText()).isEqualTo("ready");
        assertThat(done.path("cover").path("url").asText()).isNotEqualTo(oldUrl);
        assertThat(oldFile).doesNotExist();
        assertThat(coverFile(id)).exists();
    }

    @Test
    void providerFailureIsReportedAndPageStaysUsable() throws Exception {
        UPSTREAM.imageStatus = 500;
        TestClient caller = newCaller("failure");
        JsonNode page = caller.post("/api/v1/pages", Map.of("title", "失败也能看", "markdown", "正文", "narration", false, "wait_seconds", 20)).json();
        assertThat(page.path("cover").path("status").asText()).isEqualTo("failed");
        assertThat(page.path("cover").path("error").asText()).contains("HTTP 500");
        TestClient.Response html = admin.get("/p/" + page.path("id").asText());
        assertThat(html.status()).isEqualTo(200);
        assertThat(html.text()).contains("content=\"" + PUBLIC_BASE + "/default-cover.png\"");
    }

    @Test
    void disabledNarrationIsSkippedWithReason() throws Exception {
        configure(true, openAiAudio(false));
        TestClient caller = newCaller("skip");
        JsonNode page = caller.post("/api/v1/pages", Map.of("title", "无朗读", "markdown", "正文", "cover", false)).json();
        assertThat(page.path("narration").path("status").asText()).isEqualTo("skipped");
        assertThat(page.path("narration").path("reason").asText()).isEqualTo("Narration is disabled.");
        assertThat(page.path("ready").asBoolean()).isTrue();
    }

    @Test
    void mimoNarrationUsesApiKeyHeaderAndStyleTag() throws Exception {
        Map<String, Object> mimo = new LinkedHashMap<>();
        mimo.put("enabled", true);
        mimo.put("providerType", "MIMO_TTS");
        mimo.put("baseUrl", UPSTREAM.baseUrl());
        mimo.put("apiKey", "synthetic-mimo-key");
        mimo.put("voice", "苏打");
        mimo.put("style", "四川话");
        mimo.put("speed", 1.0);
        mimo.put("requestTimeoutSeconds", 30);
        mimo.put("maxChars", 8000);
        configure(false, mimo);
        int before = UPSTREAM.audioRequests.size();
        TestClient caller = newCaller("mimo");
        JsonNode page = caller.post("/api/v1/pages", Map.of("title", "方言", "markdown", "你好", "wait_seconds", 20)).json();
        assertThat(page.path("narration").path("status").asText()).isEqualTo("ready");
        assertThat(page.path("narration").path("url").asText()).contains("/audio.wav?v=");
        JsonNode request = UPSTREAM.audioRequests.get(before);
        assertThat(request.path("messages").path(0).path("content").asText()).startsWith("(四川话)方言。");
        assertThat(request.path("audio").path("voice").asText()).isEqualTo("苏打");
        assertThat(UPSTREAM.audioAuthHeaders.get(before)).isEqualTo("synthetic-mimo-key");
    }

    @Test
    void expiredPagesReturnGoneAndDeletedPagesLoseTheirFiles() throws Exception {
        TestClient caller = newCaller("expiry");
        JsonNode page = caller.post("/api/v1/pages", Map.of("title", "限时", "markdown", "正文", "narration", false,
                "expires_in_days", 7, "wait_seconds", 20)).json();
        String id = page.path("id").asText();
        assertThat(page.path("expires_at").isTextual()).isTrue();
        jdbc.update("UPDATE page SET expires_at = 1 WHERE token = ?", id);
        assertThat(admin.get("/p/" + id).status()).isEqualTo(410);
        assertThat(admin.get(admin.local(page.path("cover").path("url").asText())).status()).isEqualTo(404);

        Path directory = DATA.resolve("assets").resolve(id);
        assertThat(directory).exists();
        assertThat(caller.delete("/api/v1/pages/" + id).status()).isEqualTo(204);
        assertThat(directory).doesNotExist();
        assertThat(admin.get("/p/" + id).status()).isEqualTo(404);
    }

    @Test
    void homePageShowsOnlyAggregateNumbers() throws Exception {
        TestClient caller = newCaller("秘密调用方甲");
        JsonNode page = caller.post("/api/v1/pages", Map.of("title", "绝密家庭会议纪要", "markdown", "内部内容",
                "cover", false, "narration", false)).json();
        TestClient.Response home = new TestClient(port).get("/");
        assertThat(home.status()).isEqualTo(200);
        assertThat(home.text()).contains("分享页", "最近 30 天新建", "<table class=\"sr-only\">");
        assertThat(home.text()).doesNotContain("绝密家庭会议纪要", page.path("id").asText(), "秘密调用方甲");
        assertThat(home.header("Content-Security-Policy")).contains("script-src 'self'");
    }

    @Test
    void rejectsInvalidInput() throws Exception {
        TestClient caller = newCaller("invalid");
        TestClient.Response missing = caller.post("/api/v1/pages", Map.of("markdown", "正文"));
        assertThat(missing.status()).isEqualTo(400);
        assertThat(missing.json().path("message").asText()).isEqualTo("title is required.");
        assertThat(caller.post("/api/v1/pages", Map.of("title", "t", "markdown", "m", "source_url", "javascript:alert(1)")).json()
                .path("message").asText()).contains("source_url");
        assertThat(caller.post("/api/v1/pages", Map.of("title", "t", "markdown", "m", "colour", "red")).json()
                .path("message").asText()).isEqualTo("Unknown field(s): colour.");
        assertThat(caller.post("/api/v1/pages", Map.of("title", "t", "markdown", "m", "cover", "yes")).json()
                .path("message").asText()).isEqualTo("cover must be true or false.");
    }

    @Test
    void adminSettingsNeverExposeKeysAndRequireLogin() throws Exception {
        JsonNode settings = admin.get("/api/admin/settings").json();
        assertThat(settings.path("image").has("apiKey")).isFalse();
        assertThat(settings.path("image").path("apiKeyConfigured").asBoolean()).isTrue();
        assertThat(settings.toString()).doesNotContain("synthetic-image-key");

        TestClient anonymous = new TestClient(port);
        assertThat(anonymous.get("/api/admin/settings").status()).isEqualTo(401);
        assertThat(anonymous.post("/api/admin/login", Map.of("password", "wrong")).status()).isEqualTo(403);

        // Saving without a key keeps the stored one.
        Map<String, Object> image = imageSettings();
        image.put("apiKey", "");
        assertThat(admin.put("/api/admin/settings/image", Map.of("settings", image)).json().path("apiKeyConfigured").asBoolean()).isTrue();
        String stored = jdbc.queryForObject("SELECT value FROM settings WHERE name = 'image'", String.class);
        assertThat(stored).contains("synthetic-image-key");
    }

    private Path coverFile(String token) throws IOException {
        try (var files = Files.list(DATA.resolve("assets").resolve(token))) {
            return files.filter(path -> path.getFileName().toString().startsWith("cover-")).findFirst().orElseThrow();
        }
    }

    private TestClient newCaller(String name) throws Exception {
        JsonNode created = admin.post("/api/admin/clients", Map.of("name", name)).json();
        String key = created.path("key").asText();
        assertThat(key).startsWith("pb_");
        return admin.withKey(key);
    }

    private void configure(boolean image, Map<String, Object> audio) throws Exception {
        if (image) {
            assertThat(admin.put("/api/admin/settings/image", Map.of("settings", imageSettings())).status()).isEqualTo(200);
        }
        assertThat(admin.put("/api/admin/settings/audio", Map.of("settings", audio)).status()).isEqualTo(200);
    }

    private static Map<String, Object> imageSettings() {
        Map<String, Object> image = new LinkedHashMap<>();
        image.put("enabled", true);
        image.put("baseUrl", UPSTREAM.baseUrl());
        image.put("apiKey", "synthetic-image-key");
        image.put("model", "test-image-model");
        image.put("imageSize", "1536x1024");
        image.put("outputFormat", "png");
        image.put("requestTimeoutSeconds", 30);
        return image;
    }

    private static Map<String, Object> openAiAudio(boolean enabled) {
        Map<String, Object> audio = new LinkedHashMap<>();
        audio.put("enabled", enabled);
        audio.put("providerType", "OPENAI_COMPATIBLE");
        audio.put("baseUrl", UPSTREAM.baseUrl());
        audio.put("voice", "zh-CN-YunxiNeural");
        audio.put("speed", 1.1);
        audio.put("outputFormat", "mp3");
        audio.put("requestTimeoutSeconds", 30);
        audio.put("maxChars", 8000);
        return audio;
    }
}
