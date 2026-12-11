package io.github.shigella520.parrotbox.generation;

import io.github.shigella520.parrotbox.settings.ImageSettings;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ImageGeneratorTest {
    @Test
    void standardizeKeepsOriginalSizeAndEdges() throws IOException {
        BufferedImage source = new BufferedImage(1536, 1024, BufferedImage.TYPE_INT_RGB);
        source.setRGB(0, 0, Color.RED.getRGB());
        source.setRGB(1535, 1023, Color.BLUE.getRGB());

        for (String format : new String[]{"png", "jpg"}) {
            BufferedImage out = ImageIO.read(new ByteArrayInputStream(ImageGenerator.standardize(png(source), format)));
            assertThat(out.getWidth()).isEqualTo(1536);
            assertThat(out.getHeight()).isEqualTo(1024);
        }
        BufferedImage lossless = ImageIO.read(new ByteArrayInputStream(ImageGenerator.standardize(png(source), "png")));
        assertThat(lossless.getRGB(0, 0)).isEqualTo(Color.RED.getRGB());
        assertThat(lossless.getRGB(1535, 1023)).isEqualTo(Color.BLUE.getRGB());
    }

    @Test
    void standardizeRejectsUndecodableData() {
        assertThatThrownBy(() -> ImageGenerator.standardize(new byte[]{1, 2, 3}, "jpg"))
                .isInstanceOf(UpstreamException.class);
    }

    @Test
    void autoSizeIsSentAsFixedLandscape() {
        ImageSettings saved = new ImageSettings(true, "https://example.test", "/v1/images/generations", "k", "m",
                "auto", "auto", "png", "s", "t", 60);
        assertThat(saved.requestSize()).isEqualTo("1536x1024");
        assertThat(saved.normalized(null).imageSize()).isEqualTo("1536x1024");
        assertThat(ImageSettings.defaults().outputFormat()).isEqualTo("jpg");
    }

    private static byte[] png(BufferedImage image) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }
}
