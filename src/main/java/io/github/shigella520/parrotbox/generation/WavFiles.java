package io.github.shigella520.parrotbox.generation;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

/** Joins PCM WAV files that share one format into a single WAV file. */
final class WavFiles {
    private WavFiles() {
    }

    static byte[] concat(List<byte[]> files) throws UpstreamException {
        if (files.isEmpty()) {
            throw new UpstreamException("No audio to join.");
        }
        if (files.size() == 1) {
            return files.get(0);
        }
        byte[] format = null;
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        for (byte[] file : files) {
            Parsed parsed = parse(file);
            if (format == null) {
                format = parsed.format();
            } else if (!Arrays.equals(format, parsed.format())) {
                throw new UpstreamException("Audio segments have different WAV formats.");
            }
            data.write(parsed.data(), 0, parsed.data().length);
        }
        byte[] pcm = data.toByteArray();
        ByteBuffer out = ByteBuffer.allocate(12 + 8 + format.length + 8 + pcm.length).order(ByteOrder.LITTLE_ENDIAN);
        out.put(ascii("RIFF")).putInt(4 + 8 + format.length + 8 + pcm.length).put(ascii("WAVE"));
        out.put(ascii("fmt ")).putInt(format.length).put(format);
        out.put(ascii("data")).putInt(pcm.length).put(pcm);
        return out.array();
    }

    /** Reads the fmt and data chunks. A data size of 0 or past the end (streamed WAV) means "to end of file". */
    static Parsed parse(byte[] file) throws UpstreamException {
        if (file.length < 12 || !"RIFF".equals(text(file, 0)) || !"WAVE".equals(text(file, 8))) {
            throw new UpstreamException("Audio segment is not a WAV file.");
        }
        ByteBuffer buffer = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
        byte[] format = null;
        int offset = 12;
        while (offset + 8 <= file.length) {
            String id = text(file, offset);
            long size = Integer.toUnsignedLong(buffer.getInt(offset + 4));
            int start = offset + 8;
            if (id.equals("data")) {
                int end = size == 0 || start + size > file.length ? file.length : (int) (start + size);
                if (format == null) {
                    throw new UpstreamException("WAV data appears before its format.");
                }
                return new Parsed(format, Arrays.copyOfRange(file, start, end));
            }
            if (start + size > file.length) {
                break;
            }
            if (id.equals("fmt ")) {
                format = Arrays.copyOfRange(file, start, (int) (start + size));
            }
            // Chunks are padded to an even length.
            offset = (int) (start + size + (size % 2));
        }
        throw new UpstreamException("WAV file has no audio data.");
    }

    private static String text(byte[] bytes, int offset) {
        return new String(bytes, offset, 4, StandardCharsets.US_ASCII);
    }

    private static byte[] ascii(String value) {
        return value.getBytes(StandardCharsets.US_ASCII);
    }

    record Parsed(byte[] format, byte[] data) {
    }
}
