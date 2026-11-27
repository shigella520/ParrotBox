package io.github.shigella520.parrotbox.render;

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
import java.io.UncheckedIOException;

/**
 * The preview image used before a cover exists (or when covers are off). Drawn without text so it needs no fonts.
 */
@Component
public class DefaultCover {
    private final byte[] png;

    public DefaultCover() {
        this.png = draw();
    }

    public byte[] png() {
        return png.clone();
    }

    private static byte[] draw() {
        int width = 1200;
        int height = 630;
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
            // Three overlapping "speech bubbles".
            bubble(g, 470, 235, 150, new Color(10, 132, 255, 210));
            bubble(g, 590, 285, 120, new Color(249, 115, 22, 200));
            bubble(g, 690, 225, 96, new Color(19, 185, 129, 200));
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

    private static void bubble(Graphics2D g, int x, int y, int size, Color color) {
        g.setColor(color);
        g.fill(new Ellipse2D.Float(x, y, size, size * 0.82f));
        int[] tailX = {x + size / 5, x + size / 3, x + size / 8};
        int[] tailY = {y + (int) (size * 0.68f), y + (int) (size * 0.74f), y + (int) (size * 0.98f)};
        g.fillPolygon(tailX, tailY, 3);
    }
}
