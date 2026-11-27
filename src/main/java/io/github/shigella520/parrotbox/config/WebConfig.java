package io.github.shigella520.parrotbox.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.io.IOException;
import java.net.URI;

@Configuration
public class WebConfig implements WebMvcConfigurer {
    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        registry.addRedirectViewController("/admin", "/admin/");
        registry.addViewController("/admin/").setViewName("forward:/admin/index.html");
    }

    /** Admin pages: strict CSP, no framing, no caching so a deploy is picked up immediately. */
    @Bean
    public OncePerRequestFilter adminHeadersFilter(ParrotBoxProperties properties) {
        String origin = origin(properties.publicBaseUrl());
        String policy = "default-src 'self'; img-src 'self' data: " + origin + "; media-src 'self' data: " + origin
                + "; style-src 'self'; script-src 'self'; connect-src 'self'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'";
        return new OncePerRequestFilter() {
            @Override
            protected boolean shouldNotFilter(HttpServletRequest request) {
                String path = request.getRequestURI();
                return !(path.startsWith("/admin") || path.startsWith("/api/"));
            }

            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                    throws ServletException, IOException {
                response.setHeader("X-Robots-Tag", "noindex, nofollow");
                response.setHeader("X-Content-Type-Options", "nosniff");
                if (request.getRequestURI().startsWith("/admin")) {
                    response.setHeader("Content-Security-Policy", policy);
                    response.setHeader("X-Frame-Options", "DENY");
                    response.setHeader("Cache-Control", "no-cache");
                    response.setHeader("Referrer-Policy", "same-origin");
                }
                chain.doFilter(request, response);
            }
        };
    }

    static String origin(String base) {
        try {
            URI uri = URI.create(base);
            if (uri.getScheme() == null || uri.getHost() == null) {
                return "";
            }
            return uri.getScheme() + "://" + uri.getHost() + (uri.getPort() > 0 ? ":" + uri.getPort() : "");
        } catch (IllegalArgumentException exception) {
            return "";
        }
    }
}
