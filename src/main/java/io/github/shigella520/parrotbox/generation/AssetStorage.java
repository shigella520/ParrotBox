package io.github.shigella520.parrotbox.generation;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.Iterator;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Stores generated files under {data}/assets/{token}/. Keys are relative paths validated against that root. */
@Component
public class AssetStorage {
    private static final Logger log = LoggerFactory.getLogger(AssetStorage.class);
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_-]{8,64}/[a-z]+-\\d+\\.(png|jpg|mp3|wav)");

    private final Path root;

    public AssetStorage(Path dataDirectory) {
        this.root = dataDirectory.resolve("assets").normalize();
    }

    public String save(String token, String name, byte[] bytes) throws IOException {
        String key = token + "/" + name;
        Path target = resolve(key);
        Files.createDirectories(target.getParent());
        Path temporary = Files.createTempFile(target.getParent(), ".upload-", ".tmp");
        try {
            Files.write(temporary, bytes);
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temporary);
        }
        return key;
    }

    public Optional<Path> existing(String key) {
        if (key == null) {
            return Optional.empty();
        }
        Path path = resolve(key);
        return Files.isRegularFile(path) ? Optional.of(path) : Optional.empty();
    }

    /** Width and height read from the stored image's header, or empty when the file is missing or unreadable. */
    public Optional<int[]> imageSize(String key) {
        Optional<Path> path;
        try {
            path = existing(key);
        } catch (IllegalArgumentException exception) {
            return Optional.empty();
        }
        if (path.isEmpty()) {
            return Optional.empty();
        }
        try (ImageInputStream input = ImageIO.createImageInputStream(path.get().toFile())) {
            if (input == null) {
                return Optional.empty();
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                return Optional.empty();
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                return Optional.of(new int[]{reader.getWidth(0), reader.getHeight(0)});
            } finally {
                reader.dispose();
            }
        } catch (IOException exception) {
            log.warn("asset_image_size_failed key={} message={}", key, exception.getMessage());
            return Optional.empty();
        }
    }

    public void delete(String key) {
        if (key == null) {
            return;
        }
        try {
            Path path = resolve(key);
            Files.deleteIfExists(path);
            deleteIfEmpty(path.getParent());
        } catch (IOException | IllegalArgumentException exception) {
            log.warn("asset_delete_failed key={} message={}", key, exception.getMessage());
        }
    }

    public void deleteAll(String token) {
        Path directory = root.resolve(token).normalize();
        if (!directory.getParent().equals(root) || !Files.isDirectory(directory)) {
            return;
        }
        try (Stream<Path> files = Files.walk(directory)) {
            files.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException exception) {
                    log.warn("asset_delete_failed path={} message={}", path, exception.getMessage());
                }
            });
        } catch (IOException exception) {
            log.warn("asset_directory_delete_failed token={} message={}", token, exception.getMessage());
        }
    }

    private void deleteIfEmpty(Path directory) throws IOException {
        if (directory == null || directory.equals(root) || !Files.isDirectory(directory)) {
            return;
        }
        try (Stream<Path> entries = Files.list(directory)) {
            if (entries.findAny().isEmpty()) {
                Files.deleteIfExists(directory);
            }
        }
    }

    private Path resolve(String key) {
        if (!KEY.matcher(key).matches()) {
            throw new IllegalArgumentException("Invalid asset key.");
        }
        Path path = root.resolve(key).normalize();
        if (!path.startsWith(root)) {
            throw new IllegalArgumentException("Invalid asset key.");
        }
        return path;
    }
}
