package io.github.shigella520.parrotbox.render;

import org.springframework.stereotype.Component;

/** Renders the admin shell HTML with content-hashed CSS/JS URLs so CDN/browser caches cannot mismatch HTML and script. */
@Component
public class AdminRenderer {
    static final String CSS_PATH = "/admin/admin.css";
    static final String JS_PATH = "/admin/admin.js";

    private final String html;

    public AdminRenderer() {
        String source = Template.readText("templates/admin.html");
        String cssUrl = Template.versioned(CSS_PATH);
        String jsUrl = Template.versioned(JS_PATH);
        this.html = replaceOnce(replaceOnce(source, "\"" + CSS_PATH + "\"", "\"" + cssUrl + "\""),
                "\"" + JS_PATH + "\"", "\"" + jsUrl + "\"");
    }

    public String render() {
        return html;
    }

    private static String replaceOnce(String source, String target, String replacement) {
        int index = source.indexOf(target);
        if (index < 0) {
            throw new IllegalStateException("Admin template is missing " + target);
        }
        return source.substring(0, index) + replacement + source.substring(index + target.length());
    }
}
