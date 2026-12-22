package io.github.shigella520.parrotbox.generation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class Mp3EncoderTest {
    @TempDir
    Path dir;

    @Test
    void sendsRawPcmToTheEncoderAndReturnsItsMp3() throws Exception {
        Path args = dir.resolve("args.txt");
        Path pcm = dir.resolve("pcm.bin");
        Path script = script("printf '%s\\n' \"$@\" > '" + args + "'\ncat > '" + pcm + "'\nprintf 'ID3fake'\n");
        byte[] wav = wav(24000, 1, 16, 4000);

        byte[] mp3 = new Mp3Encoder(script.toString(), 64).encode(wav);

        assertThat(new String(mp3, StandardCharsets.US_ASCII)).isEqualTo("ID3fake");
        assertThat(Files.readAllLines(args)).containsExactly("--quiet", "-r", "-s", "24", "--bitwidth", "16",
                "--signed", "--little-endian", "-m", "m", "-b", "64", "-", "-");
        assertThat(Files.readAllBytes(pcm)).isEqualTo(Arrays.copyOfRange(wav, 44, wav.length));
    }

    @Test
    void returnsNullSoTheCallerKeepsTheWav() throws Exception {
        byte[] wav = wav(24000, 1, 16, 100);
        assertThat(new Mp3Encoder("", 64).encode(wav)).isNull();
        assertThat(new Mp3Encoder(dir.resolve("missing-lame").toString(), 64).encode(wav)).isNull();
        assertThat(new Mp3Encoder(script("cat > /dev/null\nexit 3\n").toString(), 64).encode(wav)).isNull();
        // Exit 0 but output that is not MP3.
        assertThat(new Mp3Encoder(script("cat > /dev/null\nprintf 'oops'\n").toString(), 64).encode(wav)).isNull();
        // Unsupported WAV formats and non-WAV input never reach the encoder.
        Path marker = dir.resolve("ran");
        Path touch = script("touch '" + marker + "'\ncat > /dev/null\nprintf 'ID3'\n");
        assertThat(new Mp3Encoder(touch.toString(), 64).encode(wav(24000, 1, 24, 120))).isNull();
        assertThat(new Mp3Encoder(touch.toString(), 64).encode("not wav".getBytes(StandardCharsets.UTF_8))).isNull();
        assertThat(marker).doesNotExist();
    }

    @Test
    void argumentsFollowTheWavFormat() {
        Mp3Encoder encoder = new Mp3Encoder("lame", 48);
        assertThat(encoder.arguments(fmt(22050, 2, 16))).containsSubsequence("-s", "22.05").containsSubsequence("-m", "j")
                .containsSubsequence("-b", "48");
        assertThat(encoder.arguments(fmt(44100, 3, 16))).isNull();
        assertThatThrownBy(() -> new Mp3Encoder("lame", 8)).hasMessageContaining("bitrate");
    }

    /** Runs only where lame is installed (the Docker image installs it). */
    @Test
    void realLameProducesPlayableMp3() throws Exception {
        assumeTrue(new ProcessBuilder("sh", "-c", "command -v lame").start().waitFor() == 0, "lame not installed");
        byte[] wav = wav(24000, 1, 16, 48000 * 3);
        byte[] mp3 = new Mp3Encoder("lame", 64).encode(wav);
        assertThat(mp3).isNotNull();
        assertThat(AudioGenerator.detectFormat(mp3, null)).isEqualTo("mp3");
        assertThat(mp3.length).isLessThan(wav.length / 4);
    }

    private Path script(String body) throws Exception {
        Path file = Files.createTempFile(dir, "encoder", ".sh");
        Files.writeString(file, "#!/bin/sh\n" + body);
        assertThat(file.toFile().setExecutable(true)).isTrue();
        return file;
    }

    private static byte[] fmt(int rate, int channels, int bits) {
        return Arrays.copyOfRange(wav(rate, channels, bits, 0), 20, 36);
    }

    /** A WAV whose samples form a quiet tone, so a real encoder has something to compress. */
    private static byte[] wav(int rate, int channels, int bits, int dataBytes) {
        int block = channels * bits / 8;
        ByteBuffer b = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + dataBytes).put("WAVE".getBytes(StandardCharsets.US_ASCII));
        b.put("fmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16).putShort((short) 1).putShort((short) channels)
                .putInt(rate).putInt(rate * block).putShort((short) block).putShort((short) bits);
        b.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(dataBytes);
        for (int i = 0; i + 1 < dataBytes; i += 2) {
            b.putShort((short) (Math.sin(i / 20.0) * 3000));
        }
        return b.array();
    }
}
