package io.github.shigella520.parrotbox.generation;

import io.github.shigella520.parrotbox.config.ParrotBoxProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Turns 16-bit PCM WAV into MP3 with the {@code lame} command line encoder. WAV from Qwen-TTS and
 * MiMo is about 48 KB per second of speech; 64 kbps mono MP3 is about 8 KB.
 * Encoding is best effort: when the encoder is missing or fails, {@link #encode} returns null and
 * the caller keeps the WAV.
 */
@Component
public class Mp3Encoder {
    private static final Logger log = LoggerFactory.getLogger(Mp3Encoder.class);
    static final long TIMEOUT_SECONDS = 120;

    private final String command;
    private final int bitrate;

    @Autowired
    public Mp3Encoder(ParrotBoxProperties properties) {
        this(properties.getMp3Encoder(), properties.getMp3Bitrate());
    }

    Mp3Encoder(String command, int bitrate) {
        this.command = command == null ? "" : command.strip();
        if (bitrate < 32 || bitrate > 320) {
            throw new IllegalArgumentException("MP3 bitrate must be between 32 and 320 kbps.");
        }
        this.bitrate = bitrate;
    }

    public boolean enabled() {
        return !command.isEmpty();
    }

    /** Returns MP3 bytes, or null when encoding is disabled, unsupported for this WAV, or fails. */
    public byte[] encode(byte[] wav) throws InterruptedException {
        if (!enabled()) {
            return null;
        }
        WavFiles.Parsed parsed;
        try {
            parsed = WavFiles.parse(wav);
        } catch (UpstreamException exception) {
            log.warn("mp3_encode_skipped reason={}", exception.getMessage());
            return null;
        }
        List<String> args = arguments(parsed.format());
        if (args == null) {
            log.warn("mp3_encode_skipped reason=unsupported WAV format");
            return null;
        }
        long started = System.nanoTime();
        Process process;
        try {
            process = new ProcessBuilder(args).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        } catch (IOException exception) {
            log.warn("mp3_encode_failed reason=cannot start {}: {}", command, exception.getMessage());
            return null;
        }
        // Own threads, not a shared pool: writer and reader must run at the same time or the pipes fill up.
        CompletableFuture<Void> writer = new CompletableFuture<>();
        CompletableFuture<byte[]> reader = new CompletableFuture<>();
        start("mp3-encode-in", () -> {
            write(process, parsed.data());
            writer.complete(null);
        });
        start("mp3-encode-out", () -> reader.complete(read(process)));
        try {
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                log.warn("mp3_encode_failed reason=timed out after {}s", TIMEOUT_SECONDS);
                return null;
            }
            byte[] mp3 = reader.get(10, TimeUnit.SECONDS);
            writer.get(10, TimeUnit.SECONDS);
            if (process.exitValue() != 0 || mp3 == null || !"mp3".equals(AudioGenerator.detectFormat(mp3, null))) {
                log.warn("mp3_encode_failed reason=exit {} bytes={}", process.exitValue(), mp3 == null ? 0 : mp3.length);
                return null;
            }
            log.info("mp3_encoded durationMs={} wavBytes={} mp3Bytes={} bitrate={}",
                    (System.nanoTime() - started) / 1_000_000, wav.length, mp3.length, bitrate);
            return mp3;
        } catch (ExecutionException | TimeoutException exception) {
            log.warn("mp3_encode_failed reason={}", exception.getMessage());
            return null;
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    /** lame arguments for raw PCM input, or null for anything other than 16-bit PCM mono/stereo. */
    List<String> arguments(byte[] format) {
        if (format.length < 16) {
            return null;
        }
        ByteBuffer fmt = ByteBuffer.wrap(format).order(ByteOrder.LITTLE_ENDIAN);
        int audioFormat = Short.toUnsignedInt(fmt.getShort(0));
        int channels = Short.toUnsignedInt(fmt.getShort(2));
        long sampleRate = Integer.toUnsignedLong(fmt.getInt(4));
        int bits = Short.toUnsignedInt(fmt.getShort(14));
        if (audioFormat != 1 || bits != 16 || (channels != 1 && channels != 2) || sampleRate < 8000 || sampleRate > 48000) {
            return null;
        }
        String kHz = BigDecimal.valueOf(sampleRate).movePointLeft(3).stripTrailingZeros().toPlainString();
        return List.of(command, "--quiet", "-r", "-s", kHz, "--bitwidth", "16", "--signed", "--little-endian",
                "-m", channels == 1 ? "m" : "j", "-b", Integer.toString(bitrate), "-", "-");
    }

    private static void start(String name, Runnable task) {
        Thread thread = new Thread(task, name);
        thread.setDaemon(true);
        thread.start();
    }

    private static void write(Process process, byte[] pcm) {
        try (OutputStream in = process.getOutputStream()) {
            in.write(pcm);
        } catch (IOException exception) {
            // The encoder exited early; its exit code reports the failure.
        }
    }

    private static byte[] read(Process process) {
        try (InputStream out = process.getInputStream()) {
            return out.readNBytes((int) AudioGenerator.MAX_AUDIO_BYTES);
        } catch (IOException exception) {
            return null;
        }
    }
}
