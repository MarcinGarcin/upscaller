package com.upscaller.inference_worker.imaging;

import com.upscaller.inference_worker.error.PermanentProcessingException;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.Graphics2D;
import java.awt.color.ColorSpace;
import java.awt.image.BufferedImage;
import java.awt.image.ColorModel;
import java.awt.image.Raster;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Iterator;

/**
 * Decodes an uploaded image into a upright {@code TYPE_INT_RGB} / {@code TYPE_INT_ARGB} bitmap.
 *
 * <p>Handles what plain {@code ImageIO.read + drawImage} gets wrong: grayscale (the JDK treats gray as a
 * linear colour space and brightens it when converting to RGB), 8/16-bit samples, palettes with transparency,
 * CMYK JPEGs and WebP (TwelveMonkeys readers on the class path) and the EXIF orientation of JPEGs.
 * Dimensions are read from the header first so that oversized images are rejected before decoding.
 */
public final class ImageDecoder {

    private ImageDecoder() {
    }

    public record Limits(long maxInputPixels, long maxOutputPixels) {
    }

    public static BufferedImage decode(byte[] data, int scale, Limits limits) {
        BufferedImage img = read(data, scale, limits);
        img = toRgb(img);
        int orientation = ExifOrientation.read(data);
        return orientation == 1 ? img : orient(img, orientation);
    }

    private static BufferedImage read(byte[] data, int scale, Limits limits) {
        try (ImageInputStream iis = ImageIO.createImageInputStream(new ByteArrayInputStream(data))) {
            if (iis == null) {
                throw new PermanentProcessingException("Unreadable image data");
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
            if (!readers.hasNext()) {
                throw new PermanentProcessingException("Unsupported image format");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(iis, true, true);
                long w = reader.getWidth(0);
                long h = reader.getHeight(0);
                if (w <= 0 || h <= 0) {
                    throw new PermanentProcessingException("Invalid image dimensions");
                }
                if (w * h > limits.maxInputPixels()) {
                    throw new PermanentProcessingException("Input too large: " + w + "x" + h);
                }
                if (w * h * scale * scale > limits.maxOutputPixels()) {
                    throw new PermanentProcessingException("Output would be too large at x" + scale);
                }
                BufferedImage img = reader.read(0);
                if (img == null) {
                    throw new PermanentProcessingException("Image could not be decoded");
                }
                return img;
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof PermanentProcessingException p) {
                throw p;
            }
            throw new PermanentProcessingException("Corrupt image: " + e.getMessage());
        }
    }

    /** Normalises to TYPE_INT_RGB (opaque) or TYPE_INT_ARGB (any transparency). */
    public static BufferedImage toRgb(BufferedImage src) {
        boolean alpha = src.getColorModel().hasAlpha();
        int type = alpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;
        if (src.getType() == type) {
            return src;
        }
        ColorModel cm = src.getColorModel();
        if (cm.getColorSpace().getType() == ColorSpace.TYPE_GRAY && src.getRaster().getNumBands() <= 2) {
            return fromGray(src, alpha);
        }
        BufferedImage rgb = new BufferedImage(src.getWidth(), src.getHeight(), type);
        Graphics2D g = rgb.createGraphics();
        try {
            g.drawImage(src, 0, 0, null);
        } finally {
            g.dispose();
        }
        return rgb;
    }

    /** Copies gray(+alpha) samples straight into R=G=B, scaling 16-bit to 8-bit (no colour-space conversion). */
    private static BufferedImage fromGray(BufferedImage src, boolean alpha) {
        int w = src.getWidth(), h = src.getHeight();
        Raster r = src.getRaster();
        int bits = src.getColorModel().getComponentSize(0);
        int shift = Math.max(0, bits - 8);
        BufferedImage out = new BufferedImage(w, h, alpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        int[] px = new int[w * Math.max(1, r.getNumBands())];
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            r.getPixels(0, y, w, 1, px);
            int bands = r.getNumBands();
            for (int x = 0; x < w; x++) {
                int g = clamp8(px[x * bands] >> shift);
                int a = alpha ? clamp8(px[x * bands + 1] >> shift) : 255;
                row[x] = (a << 24) | (g << 16) | (g << 8) | g;
            }
            out.setRGB(0, y, w, 1, row, 0, w);
        }
        return out;
    }

    private static int clamp8(int v) {
        return v < 0 ? 0 : Math.min(v, 255);
    }

    /** Applies an EXIF orientation (2..8) so that the result is shown upright. */
    public static BufferedImage orient(BufferedImage src, int orientation) {
        int w = src.getWidth(), h = src.getHeight();
        boolean swap = orientation >= 5;
        BufferedImage out = new BufferedImage(swap ? h : w, swap ? w : h, src.getType());
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            src.getRGB(0, y, w, 1, row, 0, w);
            for (int x = 0; x < w; x++) {
                int dx, dy;
                switch (orientation) {
                    case 2 -> { dx = w - 1 - x; dy = y; }
                    case 3 -> { dx = w - 1 - x; dy = h - 1 - y; }
                    case 4 -> { dx = x; dy = h - 1 - y; }
                    case 5 -> { dx = y; dy = x; }
                    case 6 -> { dx = h - 1 - y; dy = x; }
                    case 7 -> { dx = h - 1 - y; dy = w - 1 - x; }
                    case 8 -> { dx = y; dy = w - 1 - x; }
                    default -> { dx = x; dy = y; }
                }
                out.setRGB(dx, dy, row[x]);
            }
        }
        return out;
    }
}
