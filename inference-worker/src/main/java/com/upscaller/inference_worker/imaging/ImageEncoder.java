package com.upscaller.inference_worker.imaging;

import com.upscaller.inference_worker.error.PermanentProcessingException;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

public final class ImageEncoder {

    private ImageEncoder() {
    }

    /** @param jpegQuality 0..1, only used for JPEG */
    public static byte[] encode(BufferedImage img, OutputFormat format, float jpegQuality) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            switch (format) {
                case PNG -> {
                    if (!ImageIO.write(img, "png", out)) {
                        throw new PermanentProcessingException("No PNG writer available");
                    }
                }
                case JPEG -> writeJpeg(flattenOnWhite(img), out, jpegQuality);
                default -> throw new PermanentProcessingException("Unsupported output format " + format);
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw new PermanentProcessingException("Failed to encode " + format + ": " + e.getMessage());
        }
    }

    /** JPEG has no alpha: composite on white (like browsers / image editors do for "save as JPEG"). */
    static BufferedImage flattenOnWhite(BufferedImage img) {
        if (!img.getColorModel().hasAlpha()) {
            return img;
        }
        BufferedImage rgb = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = rgb.createGraphics();
        try {
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, rgb.getWidth(), rgb.getHeight());
            g.drawImage(img, 0, 0, null);
        } finally {
            g.dispose();
        }
        return rgb;
    }

    private static void writeJpeg(BufferedImage rgb, ByteArrayOutputStream out, float quality) throws IOException {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        try (MemoryCacheImageOutputStream ios = new MemoryCacheImageOutputStream(out)) {
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(Math.max(0.05f, Math.min(1f, quality)));
            writer.setOutput(ios);
            writer.write(null, new IIOImage(rgb, null, null), param);
        } finally {
            writer.dispose();
        }
    }
}
