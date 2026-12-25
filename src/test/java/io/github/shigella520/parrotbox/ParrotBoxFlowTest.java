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
import java.util.List;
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
        // No MP3 encoding here, so these tests also cover keeping WAV when no encoder is available.
        registry.add("parrotbox.mp3-encoder", () -> "");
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
        UPSTREAM.dashscopeStatus = 200;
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
    void dashScopeSplitsLongNarrationAndJoinsOneWav() throws Exception {
        configureChannels(List.of(channel("qwen", "阿里百炼", dashScopeAudio(true))));
        int before = UPSTREAM.dashscopeRequests.size();
        String sentence = "这一句话用来测试长文本会被拆成多段再拼接起来。";
        String markdown = sentence.repeat(60);
        TestClient caller = newCaller("dashscope");
        JsonNode page = caller.post("/api/v1/pages", Map.of("title", "百炼长文", "markdown", markdown,
                "cover", false, "wait_seconds", 20)).json();
        assertThat(page.path("narration").path("status").asText()).isEqualTo("ready");
        assertThat(page.path("narration").path("url").asText()).contains("/audio.wav?v=");

        List<JsonNode> requests = UPSTREAM.dashscopeRequests.subList(before, UPSTREAM.dashscopeRequests.size());
        assertThat(requests.size()).isGreaterThanOrEqualTo(3);
        int totalChars = 0;
        for (JsonNode request : requests) {
            String text = request.path("input").path("text").asText();
            assertThat(text.length()).isLessThanOrEqualTo(500);
            totalChars += text.length();
            assertThat(request.path("model").asText()).isEqualTo("qwen3-tts-flash");
            assertThat(request.path("input").path("voice").asText()).isEqualTo("Rocky");
            assertThat(request.path("input").path("language_type").asText()).isEqualTo("Chinese");
        }
        assertThat(UPSTREAM.dashscopeAuthHeaders.subList(before, UPSTREAM.dashscopeAuthHeaders.size()))
                .containsOnly("Bearer synthetic-dashscope-key");

        byte[] wav = admin.get(admin.local(page.path("narration").path("url").asText())).bytes();
        assertThat(new String(wav, 0, 4, java.nio.charset.StandardCharsets.US_ASCII)).isEqualTo("RIFF");
        java.nio.ByteBuffer header = java.nio.ByteBuffer.wrap(wav).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        // One header, data = 2 bytes per narrated character across all segments.
        assertThat(header.getInt(40)).isEqualTo(totalChars * 2);
        assertThat(wav.length).isEqualTo(44 + totalChars * 2);
        assertThat(header.getInt(4)).isEqualTo(wav.length - 8);
    }

    @Test
    void qwenAudioSendsDialectHintAndJoinsSegments() throws Exception {
        Map<String, Object> audio = dashScopeAudio(true);
        audio.put("providerType", "DASHSCOPE_QWEN_AUDIO_TTS");
        audio.put("voice", "xunanchuan_v3.1");
        audio.put("style", "zh-yue");
        configureChannels(List.of(channel("qa", "阿里百炼 Qwen-Audio", audio)));
        int before = UPSTREAM.qwenAudioRequests.size();
        String sentence = "呢句係用嚟測試長文會唔會拆開再駁返埋一齊嘅。";
        TestClient caller = newCaller("qwen-audio");
        JsonNode page = caller.post("/api/v1/pages", Map.of("title", "粤语长文", "markdown", sentence.repeat(200),
                "cover", false, "wait_seconds", 20)).json();
        assertThat(page.path("narration").path("status").asText()).isEqualTo("ready");
        assertThat(page.path("narration").path("url").asText()).contains("/audio.wav?v=");

        List<JsonNode> requests = UPSTREAM.qwenAudioRequests.subList(before, UPSTREAM.qwenAudioRequests.size());
        assertThat(requests.size()).isGreaterThanOrEqualTo(2);
        int totalChars = 0;
        for (JsonNode request : requests) {
            JsonNode input = request.path("input");
            assertThat(input.path("text").asText().length()).isLessThanOrEqualTo(1000);
            totalChars += input.path("text").asText().length();
            assertThat(request.path("model").asText()).isEqualTo("qwen-audio-3.1-tts-flash");
            assertThat(input.path("voice").asText()).isEqualTo("xunanchuan_v3.1");
            assertThat(input.path("format").asText()).isEqualTo("wav");
            assertThat(input.path("sample_rate").asInt()).isEqualTo(24000);
            assertThat(input.path("language_hints").toString()).isEqualTo("[\"zh-yue\"]");
            assertThat(input.has("language_type")).isFalse();
        }
        assertThat(UPSTREAM.qwenAudioAuthHeaders.subList(before, UPSTREAM.qwenAudioAuthHeaders.size()))
                .containsOnly("Bearer synthetic-dashscope-key");
        byte[] wav = admin.get(admin.local(page.path("narration").path("url").asText())).bytes();
        assertThat(wav.length).isEqualTo(44 + totalChars * 2);

        // A blank hint sends no language_hints; the saved settings fill in the endpoint and model.
        audio.put("style", "");
        configureChannels(List.of(channel("qa", "阿里百炼 Qwen-Audio", audio)));
        JsonNode saved = admin.get("/api/admin/settings").json().path("audioChannels").path(0).path("settings");
        assertThat(saved.path("endpointPath").asText()).isEqualTo("/api/v1/services/audio/tts/SpeechSynthesizer");
        assertThat(saved.path("outputFormat").asText()).isEqualTo("wav");
        int mark = UPSTREAM.qwenAudioRequests.size();
        caller.post("/api/v1/pages", Map.of("title", "普通话", "markdown", "一句普通话。", "cover", false, "wait_seconds", 20));
        assertThat(UPSTREAM.qwenAudioRequests.get(mark).path("input").has("language_hints")).isFalse();
    }

    @Test
    void fallsBackToTheNextEnabledChannelAndReportsEveryFailure() throws Exception {
        UPSTREAM.dashscopeStatus = 500;
        Map<String, Object> mimo = new LinkedHashMap<>();
        mimo.put("enabled", true);
        mimo.put("providerType", "MIMO_TTS");
        mimo.put("baseUrl", UPSTREAM.baseUrl());
        mimo.put("apiKey", "synthetic-mimo-key");
        mimo.put("voice", "苏打");
        mimo.put("speed", 1.0);
        mimo.put("requestTimeoutSeconds", 30);
        mimo.put("maxChars", 8000);
        configureChannels(List.of(channel("qwen", "阿里百炼", dashScopeAudio(true)),
                channel("off", "停用的渠道", openAiAudio(false)),
                channel("mimo", "小米备用", mimo)));
        TestClient caller = newCaller("fallback");
        JsonNode page = caller.post("/api/v1/pages", Map.of("title", "备用渠道", "markdown", "正文", "cover", false,
                "wait_seconds", 20)).json();
        assertThat(page.path("narration").path("status").asText()).isEqualTo("ready");
        assertThat(page.path("narration").path("url").asText()).contains("/audio.wav?v=");

        UPSTREAM.audioStatus = 500;
        configureChannels(List.of(channel("qwen", "阿里百炼", dashScopeAudio(true)),
                channel("main", "微软", openAiAudio(true))));
        JsonNode failed = caller.post("/api/v1/pages", Map.of("title", "全部失败", "markdown", "正文", "cover", false,
                "wait_seconds", 20)).json();
        assertThat(failed.path("narration").path("status").asText()).isEqualTo("failed");
        assertThat(failed.path("narration").path("error").asText()).contains("阿里百炼: ", "HTTP 500", "微软: ");
    }

    @Test
    void legacySingleConfigurationBecomesTheOnlyChannel() throws Exception {
        jdbc.update("DELETE FROM settings WHERE name = 'audio_channels'");
        String legacy = TestClient.MAPPER.writeValueAsString(openAiAudio(true))
                .replace("\"enabled\":true", "\"enabled\":true,\"apiKey\":\"synthetic-legacy-key\"");
        jdbc.update("INSERT INTO settings (name, value, updated_at) VALUES ('audio', ?, 1) "
                + "ON CONFLICT(name) DO UPDATE SET value = excluded.value", legacy);

        JsonNode channels = admin.get("/api/admin/settings").json().path("audioChannels");
        assertThat(channels.size()).isEqualTo(1);
        assertThat(channels.get(0).path("id").asText()).isEqualTo("legacy");
        assertThat(channels.get(0).path("name").asText()).isEqualTo("OpenAI 兼容");
        assertThat(channels.get(0).path("settings").path("apiKeyConfigured").asBoolean()).isTrue();
        assertThat(channels.toString()).doesNotContain("synthetic-legacy-key");

        int before = UPSTREAM.audioAuthHeaders.size();
        TestClient caller = newCaller("legacy");
        JsonNode page = caller.post("/api/v1/pages", Map.of("title", "旧配置", "markdown", "正文", "cover", false,
                "wait_seconds", 20)).json();
        assertThat(page.path("narration").path("status").asText()).isEqualTo("ready");
        assertThat(UPSTREAM.audioAuthHeaders.get(before)).isEqualTo("Bearer synthetic-legacy-key");
    }

    @Test
    void savingKeepsEachChannelsKeyUnlessCleared() throws Exception {
        configureChannels(List.of(channel("qwen", "阿里百炼", dashScopeAudio(true))));
        Map<String, Object> blankKey = dashScopeAudio(true);
        blankKey.put("apiKey", "");
        Map<String, Object> fresh = dashScopeAudio(false);
        fresh.put("apiKey", "");
        configureChannels(List.of(channel("qwen", "阿里百炼", blankKey), channel(null, "新渠道", fresh)));
        JsonNode channels = admin.get("/api/admin/settings").json().path("audioChannels");
        assertThat(channels.get(0).path("settings").path("apiKeyConfigured").asBoolean()).isTrue();
        assertThat(channels.get(1).path("id").asText()).startsWith("ch-");
        assertThat(channels.get(1).path("settings").path("apiKeyConfigured").asBoolean()).isFalse();
        assertThat(jdbc.queryForObject("SELECT value FROM settings WHERE name = 'audio_channels'", String.class))
                .contains("synthetic-dashscope-key");

        Map<String, Object> cleared = channel("qwen", "阿里百炼", blankKey);
        cleared.put("clearApiKey", true);
        configureChannels(List.of(cleared));
        assertThat(admin.get("/api/admin/settings").json().path("audioChannels").get(0)
                .path("settings").path("apiKeyConfigured").asBoolean()).isFalse();

        TestClient.Response duplicate = admin.put("/api/admin/settings/audio-channels", Map.of("channels",
                List.of(channel("same", "一", dashScopeAudio(false)), channel("same", "二", dashScopeAudio(false)))));
        assertThat(duplicate.status()).isEqualTo(400);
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
    void adminShellVersionsCssAndJsAssets() throws Exception {
        TestClient.Response page = admin.get("/admin/");
        assertThat(page.status()).isEqualTo(200);
        assertThat(page.text()).containsPattern("/admin/admin\\.css\\?v=[0-9a-f]{12}");
        assertThat(page.text()).containsPattern("/admin/admin\\.js\\?v=[0-9a-f]{12}");
        assertThat(page.text()).contains("{{title}}", "{{subtitle}}", "{{excerpt}}", "{{style}}");

        var jsMatcher = java.util.regex.Pattern.compile("/admin/admin\\.js\\?v=[0-9a-f]{12}").matcher(page.text());
        assertThat(jsMatcher.find()).isTrue();
        TestClient.Response js = admin.get(jsMatcher.group());
        assertThat(js.status()).isEqualTo(200);
        assertThat(js.text()).contains("CHANNEL_KINDS");

        TestClient.Response direct = admin.get("/admin/index.html");
        assertThat(direct.status()).isEqualTo(200);
        assertThat(direct.text()).isEqualTo(page.text());
    }

    @Test
    void adminSettingsNeverExposeKeysAndRequireLogin() throws Exception {
        JsonNode settings = admin.get("/api/admin/settings").json();
        assertThat(settings.path("image").has("apiKey")).isFalse();
        assertThat(settings.path("image").has("baseUrl")).isFalse();
        assertThat(settings.path("imageChannels").path(0).has("apiKey")).isFalse();
        assertThat(settings.path("imageChannels").path(0).path("apiKeyConfigured").asBoolean()).isTrue();
        assertThat(settings.toString()).doesNotContain("synthetic-image-key");

        TestClient anonymous = new TestClient(port);
        assertThat(anonymous.get("/api/admin/settings").status()).isEqualTo(401);
        assertThat(anonymous.post("/api/admin/login", Map.of("password", "wrong")).status()).isEqualTo(403);

        // Saving a channel without a key keeps the stored one; clearing removes it.
        Map<String, Object> channel = imageChannel("main", "主封面", true);
        channel.put("apiKey", "");
        assertThat(admin.put("/api/admin/settings/image-channels", Map.of("channels", List.of(channel))).json()
                .path(0).path("apiKeyConfigured").asBoolean()).isTrue();
        String stored = jdbc.queryForObject("SELECT value FROM settings WHERE name = 'image_channels'", String.class);
        assertThat(stored).contains("synthetic-image-key");
        channel.put("clearApiKey", true);
        assertThat(admin.put("/api/admin/settings/image-channels", Map.of("channels", List.of(channel))).json()
                .path(0).path("apiKeyConfigured").asBoolean()).isFalse();
        assertThat(jdbc.queryForObject("SELECT value FROM settings WHERE name = 'image_channels'", String.class))
                .doesNotContain("synthetic-image-key");
    }

    @Test
    void coverFallsBackToTheNextEnabledChannelAndReportsEveryFailure() throws Exception {
        Map<String, Object> broken = imageChannel("broken", "坏渠道", true);
        broken.put("endpointPath", "/v1/missing");
        broken.put("apiKey", "synthetic-broken-key");
        Map<String, Object> off = imageChannel("off", "停用渠道", false);
        off.put("apiKey", "synthetic-off-key");
        Map<String, Object> good = imageChannel("good", "好渠道", true);
        good.put("apiKey", "synthetic-good-key");
        configureImageChannels(List.of(broken, off, good));
        int before = UPSTREAM.imageAuthHeaders.size();
        TestClient caller = newCaller("cover-fallback");
        JsonNode page = caller.post("/api/v1/pages", Map.of("title", "封面备用", "markdown", "正文", "narration", false,
                "wait_seconds", 20)).json();
        assertThat(page.path("cover").path("status").asText()).isEqualTo("ready");
        // The broken channel's request never reaches the image handler; the disabled channel is skipped.
        assertThat(UPSTREAM.imageAuthHeaders.subList(before, UPSTREAM.imageAuthHeaders.size()))
                .containsExactly("Bearer synthetic-good-key");
        // Shared settings apply to every channel.
        assertThat(UPSTREAM.imageRequests.get(UPSTREAM.imageRequests.size() - 1).path("size").asText()).isEqualTo("1536x1024");

        UPSTREAM.imageStatus = 500;
        JsonNode failed = caller.post("/api/v1/pages", Map.of("title", "全部失败", "markdown", "正文", "narration", false,
                "wait_seconds", 20)).json();
        assertThat(failed.path("cover").path("status").asText()).isEqualTo("failed");
        assertThat(failed.path("cover").path("error").asText()).contains("坏渠道: ", "；好渠道: ", "HTTP 500")
                .doesNotContain("停用渠道");

        // Turning covers off in the shared settings skips them, whatever the channels say.
        Map<String, Object> shared = imageSettings();
        shared.put("enabled", false);
        assertThat(admin.put("/api/admin/settings/image", Map.of("settings", shared)).status()).isEqualTo(200);
        JsonNode skipped = caller.post("/api/v1/pages", Map.of("title", "关闭封面", "markdown", "正文", "narration", false)).json();
        assertThat(skipped.path("cover").path("status").asText()).isEqualTo("skipped");
        assertThat(skipped.path("cover").path("reason").asText()).isEqualTo("Cover generation is disabled.");
    }

    @Test
    void legacyCoverConfigurationBecomesTheOnlyChannelUntilChannelsAreSaved() throws Exception {
        jdbc.update("DELETE FROM settings WHERE name = 'image_channels'");
        Map<String, Object> legacy = imageSettings();
        legacy.put("baseUrl", UPSTREAM.baseUrl());
        legacy.put("endpointPath", "/v1/images/generations");
        legacy.put("apiKey", "synthetic-legacy-image-key");
        legacy.put("model", "legacy-model");
        jdbc.update("INSERT INTO settings (name, value, updated_at) VALUES ('image', ?, 1) "
                + "ON CONFLICT(name) DO UPDATE SET value = excluded.value", TestClient.MAPPER.writeValueAsString(legacy));

        JsonNode channels = admin.get("/api/admin/settings").json().path("imageChannels");
        assertThat(channels.size()).isEqualTo(1);
        assertThat(channels.get(0).path("id").asText()).isEqualTo("legacy");
        assertThat(channels.get(0).path("name").asText()).isEqualTo("默认渠道");
        assertThat(channels.get(0).path("model").asText()).isEqualTo("legacy-model");
        assertThat(channels.get(0).path("apiKeyConfigured").asBoolean()).isTrue();
        assertThat(channels.toString()).doesNotContain("synthetic-legacy-image-key");

        int before = UPSTREAM.imageAuthHeaders.size();
        TestClient caller = newCaller("legacy-cover");
        JsonNode page = caller.post("/api/v1/pages", Map.of("title", "旧封面配置", "markdown", "正文", "narration", false,
                "wait_seconds", 20)).json();
        assertThat(page.path("cover").path("status").asText()).isEqualTo("ready");
        assertThat(UPSTREAM.imageAuthHeaders.get(before)).isEqualTo("Bearer synthetic-legacy-image-key");

        // Saving the shared settings keeps the migrated provider; saving channels (blank key) keeps the key and then
        // drops the old copy from the shared row.
        assertThat(admin.put("/api/admin/settings/image", Map.of("settings", imageSettings())).status()).isEqualTo(200);
        assertThat(admin.get("/api/admin/settings").json().path("imageChannels").path(0).path("apiKeyConfigured").asBoolean()).isTrue();
        Map<String, Object> kept = imageChannel("legacy", "默认渠道", true);
        kept.put("apiKey", "");
        configureImageChannels(List.of(kept));
        assertThat(jdbc.queryForObject("SELECT value FROM settings WHERE name = 'image'", String.class))
                .doesNotContain("synthetic-legacy-image-key");
        assertThat(jdbc.queryForObject("SELECT value FROM settings WHERE name = 'image_channels'", String.class))
                .contains("synthetic-legacy-image-key");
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
            configureImageChannels(List.of(imageChannel("main", "主封面", true)));
        }
        configureChannels(List.of(channel("main", "主渠道", audio)));
    }

    private void configureImageChannels(List<Map<String, Object>> channels) throws Exception {
        TestClient.Response saved = admin.put("/api/admin/settings/image-channels", Map.of("channels", channels));
        assertThat(saved.status()).as(saved.text()).isEqualTo(200);
    }

    private static Map<String, Object> imageChannel(String id, String name, boolean enabled) {
        Map<String, Object> channel = new LinkedHashMap<>();
        channel.put("id", id);
        channel.put("name", name);
        channel.put("enabled", enabled);
        channel.put("baseUrl", UPSTREAM.baseUrl());
        channel.put("apiKey", "synthetic-image-key");
        channel.put("model", "test-image-model");
        return channel;
    }

    private void configureChannels(List<Map<String, Object>> channels) throws Exception {
        TestClient.Response saved = admin.put("/api/admin/settings/audio-channels", Map.of("channels", channels));
        assertThat(saved.status()).as(saved.text()).isEqualTo(200);
    }

    private static Map<String, Object> channel(String id, String name, Map<String, Object> settings) {
        Map<String, Object> channel = new LinkedHashMap<>();
        channel.put("id", id);
        channel.put("name", name);
        channel.put("settings", settings);
        return channel;
    }

    private static Map<String, Object> dashScopeAudio(boolean enabled) {
        Map<String, Object> audio = new LinkedHashMap<>();
        audio.put("enabled", enabled);
        audio.put("providerType", "DASHSCOPE_QWEN_TTS");
        audio.put("baseUrl", UPSTREAM.baseUrl());
        audio.put("apiKey", "synthetic-dashscope-key");
        audio.put("voice", "Rocky");
        audio.put("speed", 1.0);
        audio.put("requestTimeoutSeconds", 30);
        audio.put("maxChars", 8000);
        return audio;
    }

    private static Map<String, Object> imageSettings() {
        Map<String, Object> image = new LinkedHashMap<>();
        image.put("enabled", true);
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
