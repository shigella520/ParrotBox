package io.github.shigella520.parrotbox.web;

import io.github.shigella520.parrotbox.render.AdminRenderer;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Serves the admin shell HTML with content-hashed CSS/JS URLs. */
@RestController
public class AdminPageController {
    private static final MediaType HTML = MediaType.parseMediaType("text/html;charset=UTF-8");

    private final AdminRenderer renderer;

    public AdminPageController(AdminRenderer renderer) {
        this.renderer = renderer;
    }

    @GetMapping({"/admin/", "/admin/index.html"})
    public ResponseEntity<String> admin() {
        return ResponseEntity.ok()
                .contentType(HTML)
                .cacheControl(CacheControl.noCache())
                .body(renderer.render());
    }
}
