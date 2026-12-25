package io.github.shigella520.parrotbox.web;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.shigella520.parrotbox.client.ApiClientService;
import io.github.shigella520.parrotbox.generation.AudioGenerator;
import io.github.shigella520.parrotbox.generation.GenerationService;
import io.github.shigella520.parrotbox.generation.ImageGenerator;
import io.github.shigella520.parrotbox.page.PageRecord;
import io.github.shigella520.parrotbox.page.PageService;
import io.github.shigella520.parrotbox.settings.AudioChannel;
import io.github.shigella520.parrotbox.settings.AudioChannelInput;
import io.github.shigella520.parrotbox.settings.AudioSettings;
import io.github.shigella520.parrotbox.settings.GeneralSettings;
import io.github.shigella520.parrotbox.settings.ImageChannel;
import io.github.shigella520.parrotbox.settings.ImageChannelInput;
import io.github.shigella520.parrotbox.settings.ImageSettings;
import io.github.shigella520.parrotbox.settings.SettingsService;
import io.github.shigella520.parrotbox.settings.Text;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Admin API behind password login. Settings responses never include API keys. */
@RestController
@RequestMapping("/api/admin")
public class AdminController {
    private static final String TEST_TEXT = "你好，这里是 ParrotBox。这是一段朗读测试，用来确认语音合成的配置是否正常。";
    private static final String TEST_TITLE = "ParrotBox 封面测试";
    private static final String TEST_MARKDOWN = "一只色彩鲜艳的鹦鹉站在书堆上，正对着麦克风朗读一份周报。";

    private final AdminAuth auth;
    private final PageService pages;
    private final PageJson json;
    private final ApiClientService clients;
    private final SettingsService settings;
    private final ImageGenerator images;
    private final AudioGenerator audios;
    private final ObjectMapper mapper;

    public AdminController(AdminAuth auth, PageService pages, PageJson json, ApiClientService clients,
                           SettingsService settings, ImageGenerator images, AudioGenerator audios, ObjectMapper mapper) {
        this.auth = auth;
        this.pages = pages;
        this.json = json;
        this.clients = clients;
        this.settings = settings;
        this.images = images;
        this.audios = audios;
        this.mapper = mapper;
    }

    @GetMapping("/session")
    public Map<String, Object> session(HttpServletRequest request) {
        return Map.of("enabled", auth.enabled(), "authenticated", auth.authenticated(request));
    }

    @PostMapping("/login")
    public ResponseEntity<Map<String, Object>> login(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        String cookie = auth.login(PageJson.string(body, "password"), request);
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, cookie).body(Map.of("authenticated", true));
    }

    @PostMapping("/logout")
    public ResponseEntity<Map<String, Object>> logout(HttpServletRequest request) {
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, auth.logout(request)).body(Map.of("authenticated", false));
    }

    // ---- Pages ----

    @GetMapping("/pages")
    public Map<String, Object> pages(@RequestParam(required = false) String status,
                                     @RequestParam(required = false) String q,
                                     @RequestParam(required = false) Long client,
                                     @RequestParam(defaultValue = "20") int limit,
                                     @RequestParam(defaultValue = "0") int offset,
                                     HttpServletRequest request) {
        auth.require(request);
        Map<Long, String> names = clientNames();
        List<Map<String, Object>> items = pages.list(client, status, q, limit, offset).stream()
                .map(page -> {
                    Map<String, Object> view = json.adminView(page, names.get(page.clientId()));
                    view.remove("markdown");
                    return view;
                })
                .toList();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("pages", items);
        result.put("total", pages.count(client, status, q));
        return result;
    }

    @GetMapping("/pages/{id}")
    public Map<String, Object> page(@PathVariable String id, HttpServletRequest request) {
        auth.require(request);
        return detail(pages.get(id, null));
    }

    @PostMapping("/pages/{id}/revoke")
    public Map<String, Object> revoke(@PathVariable String id, HttpServletRequest request) {
        auth.require(request);
        return detail(pages.revoke(id, null));
    }

    @PostMapping("/pages/{id}/restore")
    public Map<String, Object> restore(@PathVariable String id, HttpServletRequest request) {
        auth.require(request);
        return detail(pages.restore(id));
    }

    @PostMapping("/pages/{id}/regenerate")
    public Map<String, Object> regenerate(@PathVariable String id, @RequestBody Map<String, Object> body,
                                          HttpServletRequest request) {
        auth.require(request);
        boolean cover = Boolean.TRUE.equals(PageJson.bool(body, "cover"));
        boolean narration = Boolean.TRUE.equals(PageJson.bool(body, "narration"));
        return detail(pages.regenerate(id, null, cover, narration));
    }

    @PostMapping("/pages/{id}/expiry")
    public Map<String, Object> expiry(@PathVariable String id, @RequestBody Map<String, Object> body,
                                      HttpServletRequest request) {
        auth.require(request);
        return detail(pages.setExpiry(id, PageJson.integer(body, "days")));
    }

    @DeleteMapping("/pages/{id}")
    public ResponseEntity<Void> delete(@PathVariable String id, HttpServletRequest request) {
        auth.require(request);
        pages.delete(id, null);
        return ResponseEntity.noContent().build();
    }

    private Map<String, Object> detail(PageRecord page) {
        return json.adminView(page, clientNames().get(page.clientId()));
    }

    private Map<Long, String> clientNames() {
        return clients.list().stream().collect(Collectors.toMap(ApiClientService.ApiClient::id,
                ApiClientService.ApiClient::name, (a, b) -> a, HashMap::new));
    }

    // ---- Clients ----

    @GetMapping("/clients")
    public List<ApiClientService.ApiClient> clients(HttpServletRequest request) {
        auth.require(request);
        return clients.list();
    }

    @PostMapping("/clients")
    public ApiClientService.CreatedClient createClient(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        auth.require(request);
        return clients.create(PageJson.string(body, "name"));
    }

    @PatchMapping("/clients/{id}")
    public ApiClientService.ApiClient updateClient(@PathVariable long id, @RequestBody Map<String, Object> body,
                                                   HttpServletRequest request) {
        auth.require(request);
        ApiClientService.ApiClient client = null;
        String name = PageJson.string(body, "name");
        if (name != null) {
            client = clients.rename(id, name);
        }
        Boolean enabled = PageJson.bool(body, "enabled");
        if (enabled != null) {
            client = clients.setEnabled(id, enabled);
        }
        if (client == null) {
            throw new IllegalArgumentException("Nothing to update.");
        }
        return client;
    }

    @DeleteMapping("/clients/{id}")
    public ResponseEntity<Void> deleteClient(@PathVariable long id, HttpServletRequest request) {
        auth.require(request);
        clients.delete(id);
        return ResponseEntity.noContent().build();
    }

    // ---- Settings ----

    @GetMapping("/settings")
    public Map<String, Object> allSettings(HttpServletRequest request) {
        auth.require(request);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("image", sharedImage(settings.image()));
        result.put("imageChannels", maskedImageChannels(settings.imageChannels()));
        result.put("audioChannels", maskedChannels(settings.audioChannels()));
        result.put("general", settings.general());
        return result;
    }

    /** Saves the cover settings shared by all channels. Provider fields in the body are ignored. */
    @PutMapping("/settings/image")
    public Map<String, Object> saveImage(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        auth.require(request);
        return sharedImage(settings.saveImage(convert(body.get("settings"), ImageSettings.class)));
    }

    /** Replaces the cover channel list (order = priority). Blank API keys keep the stored key per channel id. */
    @PutMapping("/settings/image-channels")
    public List<Map<String, Object>> saveImageChannels(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        auth.require(request);
        if (!(body.get("channels") instanceof List<?> raw)) {
            throw new IllegalArgumentException("channels must be a list.");
        }
        List<ImageChannelInput> inputs = new ArrayList<>();
        for (Object item : raw) {
            if (!(item instanceof Map<?, ?> map)) {
                throw new IllegalArgumentException("Each channel must be an object.");
            }
            Map<Object, Object> channel = new LinkedHashMap<>(map);
            boolean clear = Boolean.TRUE.equals(channel.remove("clearApiKey"));
            inputs.add(new ImageChannelInput(convert(channel, ImageChannel.class), clear));
        }
        return maskedImageChannels(settings.saveImageChannels(inputs));
    }

    /** Shared cover settings without the legacy provider fields, which now live in the channels. */
    private static Map<String, Object> sharedImage(ImageSettings image) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("enabled", image.enabled());
        json.put("imageSize", image.imageSize());
        json.put("quality", image.quality());
        json.put("outputFormat", image.outputFormat());
        json.put("stylePrompt", image.stylePrompt());
        json.put("promptTemplate", image.promptTemplate());
        json.put("requestTimeoutSeconds", image.requestTimeoutSeconds());
        return json;
    }

    private List<Map<String, Object>> maskedImageChannels(List<ImageChannel> channels) {
        return channels.stream().map(channel -> masked(channel, ImageChannel::apiKey)).toList();
    }

    /** Replaces the narration channel list (order = priority). Blank API keys keep the stored key per channel id. */
    @PutMapping("/settings/audio-channels")
    public List<Map<String, Object>> saveAudioChannels(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        auth.require(request);
        if (!(body.get("channels") instanceof List<?> raw)) {
            throw new IllegalArgumentException("channels must be a list.");
        }
        List<AudioChannelInput> inputs = new ArrayList<>();
        for (Object item : raw) {
            if (!(item instanceof Map<?, ?> map)) {
                throw new IllegalArgumentException("Each channel must be an object.");
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> channel = (Map<String, Object>) map;
            inputs.add(new AudioChannelInput(
                    PageJson.string(channel, "id"),
                    PageJson.string(channel, "name"),
                    convert(channel.get("settings"), AudioSettings.class),
                    Boolean.TRUE.equals(PageJson.bool(channel, "clearApiKey"))));
        }
        return maskedChannels(settings.saveAudioChannels(inputs));
    }

    private List<Map<String, Object>> maskedChannels(List<AudioChannel> channels) {
        return channels.stream().map(channel -> {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("id", channel.id());
            json.put("name", channel.name());
            json.put("settings", masked(channel.settings(), AudioSettings::apiKey));
            return json;
        }).toList();
    }

    @PutMapping("/settings/general")
    public GeneralSettings saveGeneral(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        auth.require(request);
        return settings.saveGeneral(convert(body.get("settings"), GeneralSettings.class));
    }

    /** Generates one image with the submitted (unsaved) settings. This calls the paid provider once. */
    @PostMapping("/settings/image/test")
    public Map<String, Object> testImage(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        auth.require(request);
        long started = System.nanoTime();
        try {
            // Shared settings and one channel, both as currently shown in the form (unsaved).
            ImageSettings shared = convert(body.get("settings"), ImageSettings.class).normalized(null);
            String channelId = PageJson.string(body, "channelId");
            ImageChannel channel = convert(body.get("channel"), ImageChannel.class)
                    .normalized(channelId, "test", settings.imageChannel(channelId));
            ImageSettings config = shared.forChannel(channel);
            String problem = config.readinessProblem();
            if (problem != null) {
                return testResult(false, problem, started, null);
            }
            PageRecord sample = samplePage();
            ImageGenerator.GeneratedImage image = images.generate(config, GenerationService.coverPrompt(sample, config));
            String type = "jpg".equals(image.format()) ? "image/jpeg" : "image/png";
            return testResult(true, "Image generated.", started,
                    "data:" + type + ";base64," + Base64.getEncoder().encodeToString(image.bytes()));
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return testResult(false, "Interrupted.", started, null);
        } catch (Exception exception) {
            return testResult(false, Text.orDefault(exception.getMessage(), exception.getClass().getSimpleName()), started, null);
        }
    }

    /** Synthesizes a short sample with the submitted (unsaved) settings. */
    @PostMapping("/settings/audio/test")
    public Map<String, Object> testAudio(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        auth.require(request);
        long started = System.nanoTime();
        try {
            // An unchanged (blank) key falls back to the key stored for this channel.
            AudioSettings form = convert(body.get("settings"), AudioSettings.class)
                    .normalized(settings.audioChannelSettings(PageJson.string(body, "channelId")));
            AudioSettings config = new AudioSettings(true, form.providerType(), form.baseUrl(), form.endpointPath(),
                    form.apiKey(), form.model(), form.voice(), form.speed(), form.pitch(), form.style(),
                    form.outputFormat(), form.requestTimeoutSeconds(), form.maxChars());
            String problem = config.readinessProblem();
            if (problem != null) {
                return testResult(false, problem, started, null);
            }
            AudioGenerator.GeneratedAudio audio = audios.generate(config, TEST_TEXT);
            String type = "wav".equals(audio.format()) ? "audio/wav" : "audio/mpeg";
            return testResult(true, "Audio generated.", started,
                    "data:" + type + ";base64," + Base64.getEncoder().encodeToString(audio.bytes()));
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return testResult(false, "Interrupted.", started, null);
        } catch (Exception exception) {
            return testResult(false, Text.orDefault(exception.getMessage(), exception.getClass().getSimpleName()), started, null);
        }
    }

    private static PageRecord samplePage() {
        long now = Instant.now().toEpochMilli();
        return new PageRecord(0, "sample", null, TEST_TITLE, null, TEST_MARKDOWN, null, null, null,
                PageRecord.ACTIVE, io.github.shigella520.parrotbox.page.AssetStatus.SKIPPED, 0, null, 0, null,
                io.github.shigella520.parrotbox.page.AssetStatus.SKIPPED, 0, null, null, 0, null, false, 0, null,
                now, now, null);
    }

    private static Map<String, Object> testResult(boolean ok, String message, long started, String dataUrl) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ok", ok);
        result.put("message", message);
        result.put("durationMs", (System.nanoTime() - started) / 1_000_000);
        if (dataUrl != null) {
            result.put("dataUrl", dataUrl);
        }
        return result;
    }

    private <T> Map<String, Object> masked(T value, Function<T, String> key) {
        Map<String, Object> map = mapper.convertValue(value, new TypeReference<LinkedHashMap<String, Object>>() {
        });
        map.remove("apiKey");
        map.put("apiKeyConfigured", !Text.isBlank(key.apply(value)));
        return map;
    }

    private <T> T convert(Object value, Class<T> type) {
        if (!(value instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("settings object is required.");
        }
        Map<Object, Object> copy = new LinkedHashMap<>(map);
        copy.remove("apiKeyConfigured");
        try {
            return mapper.convertValue(copy, type);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("Settings contain invalid values.");
        }
    }
}
