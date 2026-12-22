package io.github.shigella520.parrotbox.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Locale;

@ConfigurationProperties(prefix = "parrotbox")
public class ParrotBoxProperties {
    /** Public origin used in share links and Open Graph tags, e.g. https://parrotbox.example.com. */
    private String baseUrl = "http://localhost:8080";
    /** Directory holding the SQLite database and generated assets. */
    private String dataDir = "./data";
    /** Admin UI password; the admin UI is disabled when blank. */
    private String adminPassword = "";
    /** auto | true | false. auto marks the cookie Secure when base-url is https. */
    private String adminCookieSecure = "auto";
    /** Concurrent cover/audio generation jobs. */
    private int workerThreads = 3;
    /** MP3 encoder command (lame) used to shrink WAV narration; blank keeps WAV. */
    private String mp3Encoder = "lame";
    /** MP3 bitrate in kbps for encoded narration. */
    private int mp3Bitrate = 64;

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    /** Base URL without trailing slashes. */
    public String publicBaseUrl() {
        String value = baseUrl == null ? "" : baseUrl.strip();
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }

    public boolean secureCookie() {
        String mode = adminCookieSecure == null ? "auto" : adminCookieSecure.strip().toLowerCase(Locale.ROOT);
        return switch (mode) {
            case "true" -> true;
            case "false" -> false;
            default -> publicBaseUrl().toLowerCase(Locale.ROOT).startsWith("https://");
        };
    }

    public String getDataDir() {
        return dataDir;
    }

    public void setDataDir(String dataDir) {
        this.dataDir = dataDir;
    }

    public String getAdminPassword() {
        return adminPassword;
    }

    public void setAdminPassword(String adminPassword) {
        this.adminPassword = adminPassword;
    }

    public String getAdminCookieSecure() {
        return adminCookieSecure;
    }

    public void setAdminCookieSecure(String adminCookieSecure) {
        this.adminCookieSecure = adminCookieSecure;
    }

    public int getWorkerThreads() {
        return workerThreads;
    }

    public void setWorkerThreads(int workerThreads) {
        this.workerThreads = workerThreads;
    }

    public String getMp3Encoder() {
        return mp3Encoder;
    }

    public void setMp3Encoder(String mp3Encoder) {
        this.mp3Encoder = mp3Encoder;
    }

    public int getMp3Bitrate() {
        return mp3Bitrate;
    }

    public void setMp3Bitrate(int mp3Bitrate) {
        this.mp3Bitrate = mp3Bitrate;
    }
}
