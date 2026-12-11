package io.github.shigella520.parrotbox.render;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RadialGradientPaint;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

/**
 * The preview image used before a cover exists (or when covers are off): the app icon on the brand backdrop.
 * Drawn without text so it needs no fonts.
 */
@Component
public class DefaultCover {
    public static final int WIDTH = 1200;
    public static final int HEIGHT = 630;

    private final byte[] png;

    public DefaultCover() {
        this.png = draw();
    }

    public byte[] png() {
        return png.clone();
    }

    private static byte[] draw() {
        int width = WIDTH;
        int height = HEIGHT;
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setPaint(new GradientPaint(0, 0, new Color(0xf8f7f3), 0, height, new Color(0xece9e3)));
            g.fillRect(0, 0, width, height);
            glow(g, 160, 90, 420, new Color(244, 146, 66, 120));
            glow(g, 1040, 180, 460, new Color(76, 138, 255, 110));
            glow(g, 620, 620, 380, new Color(19, 185, 129, 70));
            g.setColor(new Color(20, 20, 20, 10));
            for (int x = 0; x < width; x += 44) {
                g.drawLine(x, 0, x, height);
            }
            for (int y = 0; y < height; y += 44) {
                g.drawLine(0, y, width, y);
            }
            BufferedImage icon = icon();
            int size = 380;
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(icon, (width - size) / 2, (height - size) / 2, size, size, null);
        } finally {
            g.dispose();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            ImageIO.write(image, "png", out);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        return out.toByteArray();
    }

    private static void glow(Graphics2D g, int x, int y, int radius, Color color) {
        g.setPaint(new RadialGradientPaint(new Point2D.Float(x, y), radius, new float[]{0f, 1f},
                new Color[]{color, new Color(color.getRed(), color.getGreen(), color.getBlue(), 0)}));
        g.fill(new Ellipse2D.Float(x - radius, y - radius, radius * 2f, radius * 2f));
    }

    private static BufferedImage icon() {
        try (InputStream input = new ClassPathResource("static/icon-512.png").getInputStream()) {
            BufferedImage icon = ImageIO.read(input);
            if (icon == null) {
                throw new IOException("App icon is not a readable image.");
            }
            return icon;
        } catch (IOException exception) {
            throw new UncheckedIOException("Cannot read the app icon for the default cover.", exception);
        }
    }
}
