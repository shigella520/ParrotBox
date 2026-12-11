package io.github.shigella520.parrotbox.generation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.shigella520.parrotbox.settings.ImageSettings;
import io.github.shigella520.parrotbox.settings.Text;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Base64;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Calls an OpenAI Images compatible endpoint and stores the result at its original size.
 * Re-encoding through ImageIO drops any metadata in the provider's file.
 */
@Component
public class ImageGenerator {
    private static final Logger log = LoggerFactory.getLogger(ImageGenerator.class);
    private static final long MAX_IMAGE_BYTES = 20L * 1024 * 1024;
    private static final int MAX_REDIRECTS = 5;
    private static final long MAX_PIXELS = 4096L * 4096;
    private static final float JPEG_QUALITY = 0.9f;

    private final HttpClient httpClient;
    private final ObjectMapper mapper;

    public ImageGenerator(HttpClient httpClient, ObjectMapper mapper) {
        this.httpClient = httpClient;
        this.mapper = mapper;
    }

    public GeneratedImage generate(ImageSettings settings, String prompt) throws IOException, InterruptedException {
        URI endpoint = Upstream.endpoint(settings.baseUrl(), settings.endpointPath());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", settings.model());
        body.put("prompt", prompt);
        body.put("n", 1);
        body.put("size", settings.requestSize());
        if (!Text.isBlank(settings.quality())) {
            body.put("quality", settings.quality());
        }
        body.put("output_format", "jpg".equals(settings.outputFormat()) ? "jpeg" : settings.outputFormat());
        body.put("moderation", "auto");
        byte[] payload = mapper.writeValueAsBytes(body);

        HttpRequest.Builder request = HttpRequest.newBuilder(endpoint)
                .timeout(Upstream.timeout(settings.requestTimeoutSeconds()))
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(payload));
        if (!Text.isBlank(settings.apiKey())) {
            request.header("Authorization", "Bearer " + settings.apiKey());
        }
        long started = System.nanoTime();
        log.info("image_request_start model={} size={} quality={} endpoint={}", settings.model(), settings.requestSize(),
                settings.quality(), endpoint);
        HttpResponse<byte[]> response = Upstream.send(httpClient, request.build(), settings.requestTimeoutSeconds());
        long durationMs = (System.nanoTime() - started) / 1_000_000;
        if (response.statusCode() >= 400) {
            log.warn("image_request_http_error status={} durationMs={} requestId={}", response.statusCode(), durationMs,
                    Upstream.requestId(response.headers()));
            throw Upstream.httpError("Image provider", response);
        }
        JsonNode first = mapper.readTree(response.body()).path("data").path(0);
        String base64 = first.path("b64_json").asText("");
        String url = first.path("url").asText("");
        byte[] source;
        if (!base64.isBlank()) {
            source = decodeBase64(base64);
        } else if (!url.isBlank()) {
            source = download(URI.create(url.strip()), settings.requestTimeoutSeconds());
        } else {
            throw new UpstreamException("Image provider response did not include data[0].b64_json or data[0].url.");
        }
        byte[] cover = standardize(source, settings.outputFormat());
        log.info("image_request_success durationMs={} requestId={} bytes={}", durationMs,
                Upstream.requestId(response.headers()), cover.length);
        return new GeneratedImage(cover, settings.outputFormat(), durationMs);
    }

    private byte[] decodeBase64(String value) throws UpstreamException {
        String data = value.contains(",") ? value.substring(value.indexOf(',') + 1) : value;
        try {
            byte[] bytes = Base64.getMimeDecoder().decode(data);
            if (bytes.length > MAX_IMAGE_BYTES) {
                throw new UpstreamException("Image response exceeded 20 MB.");
            }
            return bytes;
        } catch (IllegalArgumentException exception) {
            throw new UpstreamException("Image provider returned invalid base64 data.");
        }
    }

    private byte[] download(URI uri, int timeoutSeconds) throws IOException, InterruptedException {
        URI current = uri;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            validateDownloadTarget(current);
            HttpRequest request = HttpRequest.newBuilder(current).timeout(Upstream.timeout(timeoutSeconds)).GET().build();
            HttpResponse<byte[]> response = Upstream.send(httpClient, request, timeoutSeconds);
            int status = response.statusCode();
            if (status >= 300 && status < 400) {
                String location = response.headers().firstValue("Location")
                        .orElseThrow(() -> new UpstreamException("Image URL redirect had no Location."));
                current = current.resolve(location);
                continue;
            }
            if (status >= 400) {
                throw new UpstreamException("Image URL returned HTTP " + status + ".");
            }
            String type = response.headers().firstValue("Content-Type").orElse("").toLowerCase(Locale.ROOT);
            if (!type.startsWith("image/")) {
                throw new UpstreamException("Image URL returned a non-image content type.");
            }
            if (response.body().length > MAX_IMAGE_BYTES) {
                throw new UpstreamException("Downloaded image exceeded 20 MB.");
            }
            return response.body();
        }
        throw new UpstreamException("Image URL redirected too many times.");
    }

    /** Provider-returned URLs must not reach the local network. */
    static void validateDownloadTarget(URI uri) throws UpstreamException {
        if (!"http".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(uri.getScheme())) {
            throw new UpstreamException("Image URL must use http or https.");
        }
        if (Text.isBlank(uri.getHost())) {
            throw new UpstreamException("Image URL has no host.");
        }
        try {
            for (InetAddress address : InetAddress.getAllByName(uri.getHost())) {
                byte[] raw = address.getAddress();
                boolean uniqueLocal = raw.length == 16 && (raw[0] & 0xfe) == 0xfc;
                if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                        || address.isSiteLocalAddress() || address.isMulticastAddress() || uniqueLocal) {
                    throw new UpstreamException("Image URL host is not allowed.");
                }
            }
        } catch (UnknownHostException exception) {
            throw new UpstreamException("Image URL host could not be resolved.");
        }
    }

    /**
     * Re-encodes the provider image at its original size. iMessage shows link previews at the image's own
     * aspect ratio, so nothing is cropped or resized; re-encoding only strips the provider's metadata.
     */
    static byte[] standardize(byte[] source, String format) throws IOException {
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(source));
        if (image == null) {
            throw new UpstreamException("Image response could not be decoded.");
        }
        int width = image.getWidth();
        int height = image.getHeight();
        if (width < 1 || height < 1 || (long) width * height > MAX_PIXELS) {
            throw new UpstreamException("Image dimensions are not supported.");
        }
        boolean jpg = "jpg".equals(format);
        BufferedImage output = new BufferedImage(width, height, jpg ? BufferedImage.TYPE_INT_RGB : BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = output.createGraphics();
        try {
            if (jpg) {
                graphics.setColor(Color.WHITE);
                graphics.fillRect(0, 0, width, height);
            }
            graphics.drawImage(image, 0, 0, null);
        } finally {
            graphics.dispose();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (jpg) {
            writeJpeg(output, out);
        } else if (!ImageIO.write(output, format, out)) {
            throw new IOException("Image output format is not supported.");
        }
        return out.toByteArray();
    }

    private static void writeJpeg(BufferedImage image, ByteArrayOutputStream out) throws IOException {
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpg");
        if (!writers.hasNext()) {
            throw new IOException("Image output format is not supported.");
        }
        ImageWriter writer = writers.next();
        ImageWriteParam param = writer.getDefaultWriteParam();
        param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        param.setCompressionQuality(JPEG_QUALITY);
        try (ImageOutputStream stream = ImageIO.createImageOutputStream(out)) {
            writer.setOutput(stream);
            writer.write(null, new IIOImage(image, null, null), param);
        } finally {
            writer.dispose();
        }
    }

    public record GeneratedImage(byte[] bytes, String format, long durationMs) {
    }
}
