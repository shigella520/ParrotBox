package io.github.shigella520.parrotbox.web;

import io.github.shigella520.parrotbox.client.ApiClientService;
import io.github.shigella520.parrotbox.page.PageRecord;
import io.github.shigella520.parrotbox.page.PageService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** HTTP API for programs that do not speak MCP. Same capabilities and limits as the MCP tools. */
@RestController
@RequestMapping("/api/v1")
public class ApiController {
    private final PageService pages;
    private final PageJson json;
    private final ClientAuth auth;

    public ApiController(PageService pages, PageJson json, ClientAuth auth) {
        this.pages = pages;
        this.json = json;
        this.auth = auth;
    }

    @PostMapping("/pages")
    public ResponseEntity<Map<String, Object>> create(@RequestBody Map<String, Object> body, HttpServletRequest request)
            throws InterruptedException {
        ApiClientService.ApiClient client = auth.require(request);
        PageRecord page = pages.create(PageJson.createRequest(body), client.id());
        page = pages.awaitSettled(page.token(), client.id(), PageJson.integer(body, "wait_seconds"));
        return ResponseEntity.status(HttpStatus.CREATED).body(json.view(page));
    }

    @GetMapping("/pages")
    public Map<String, Object> list(@RequestParam(required = false) String status,
                                    @RequestParam(defaultValue = "20") int limit,
                                    @RequestParam(defaultValue = "0") int offset,
                                    HttpServletRequest request) {
        ApiClientService.ApiClient client = auth.require(request);
        List<Map<String, Object>> items = pages.list(client.id(), status, null, limit, offset).stream()
                .map(json::summary).toList();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("pages", items);
        result.put("total", pages.count(client.id(), status, null));
        return result;
    }

    @GetMapping("/pages/{id}")
    public Map<String, Object> get(@PathVariable String id,
                                   @RequestParam(name = "wait_seconds", required = false) Integer waitSeconds,
                                   HttpServletRequest request) throws InterruptedException {
        ApiClientService.ApiClient client = auth.require(request);
        return json.view(pages.awaitSettled(id, client.id(), waitSeconds));
    }

    @PostMapping("/pages/{id}/regenerate")
    public Map<String, Object> regenerate(@PathVariable String id, @RequestBody(required = false) Map<String, Object> body,
                                          HttpServletRequest request) {
        ApiClientService.ApiClient client = auth.require(request);
        Map<String, Object> args = body == null ? Map.of() : body;
        PageJson.rejectUnknown(args, Set.of("cover", "narration"));
        boolean cover = !Boolean.FALSE.equals(PageJson.bool(args, "cover"));
        boolean narration = !Boolean.FALSE.equals(PageJson.bool(args, "narration"));
        return json.view(pages.regenerate(id, client.id(), cover, narration));
    }

    @PostMapping("/pages/{id}/revoke")
    public Map<String, Object> revoke(@PathVariable String id, HttpServletRequest request) {
        ApiClientService.ApiClient client = auth.require(request);
        return json.view(pages.revoke(id, client.id()));
    }

    @DeleteMapping("/pages/{id}")
    public ResponseEntity<Void> delete(@PathVariable String id, HttpServletRequest request) {
        ApiClientService.ApiClient client = auth.require(request);
        pages.delete(id, client.id());
        return ResponseEntity.noContent().build();
    }
}
