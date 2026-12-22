package io.github.shigella520.parrotbox.generation;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AudioGeneratorSegmentsTest {
    @Test
    void segmentsBreakAtSentencesAndNeverExceedTheLimit() {
        String text = "第一句。第二句！" + "很长".repeat(400) + "。最后一句？";
        List<String> segments = AudioGenerator.segments(text, 500);
        assertThat(segments).allSatisfy(segment -> assertThat(segment.length()).isLessThanOrEqualTo(500));
        assertThat(String.join("", segments)).isEqualTo(text);
        assertThat(segments.get(0)).startsWith("第一句。第二句！");
        assertThat(segments.get(segments.size() - 1)).endsWith("最后一句？");
        assertThat(AudioGenerator.segments("  \n ", 500)).isEmpty();
    }

    @Test
    void wavFilesJoinIntoOneHeaderAndRejectMixedFormats() throws Exception {
        byte[] joined = WavFiles.concat(List.of(wav(24000, 10), wav(24000, 6)));
        ByteBuffer header = ByteBuffer.wrap(joined).order(ByteOrder.LITTLE_ENDIAN);
        assertThat(new String(joined, 0, 4, StandardCharsets.US_ASCII)).isEqualTo("RIFF");
        assertThat(header.getInt(40)).isEqualTo(16);
        assertThat(joined.length).isEqualTo(44 + 16);
        assertThat(header.getInt(4)).isEqualTo(joined.length - 8);
        assertThatThrownBy(() -> WavFiles.concat(List.of(wav(24000, 4), wav(16000, 4))))
                .hasMessageContaining("different WAV formats");
        assertThatThrownBy(() -> WavFiles.concat(List.of(wav(24000, 4), "not a wav file".getBytes(StandardCharsets.UTF_8))))
                .hasMessageContaining("not a WAV");
    }

    @Test
    void streamedWavWithUnknownDataSizeReadsToTheEnd() throws Exception {
        byte[] streamed = wav(24000, 8);
        ByteBuffer.wrap(streamed).order(ByteOrder.LITTLE_ENDIAN).putInt(40, 0);
        assertThat(WavFiles.parse(streamed).data()).hasSize(8);
    }

    private static byte[] wav(int rate, int dataBytes) {
        ByteBuffer b = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + dataBytes).put("WAVE".getBytes(StandardCharsets.US_ASCII));
        b.put("fmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16).putShort((short) 1).putShort((short) 1)
                .putInt(rate).putInt(rate * 2).putShort((short) 2).putShort((short) 16);
        b.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(dataBytes);
        for (int i = 0; i < dataBytes; i++) {
            b.put((byte) i);
        }
        return b.array();
    }
}
