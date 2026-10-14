package com.upscaller.inference_worker.imaging;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;

import static org.junit.jupiter.api.Assertions.*;

class ImageEncoderTest {

    static BufferedImage ramp(boolean alpha) {
        BufferedImage img = new BufferedImage(32, 16, alpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 32; x++) {
                int a = alpha ? (x * 255 / 31) : 255;
                img.setRGB(x, y, (a << 24) | (200 << 16) | (30 << 8) | 20);
            }
        }
        return img;
    }

    @Test
    void pngKeepsAlphaLosslessly() throws IOException {
        BufferedImage in = ramp(true);
        BufferedImage out = ImageIO.read(new ByteArrayInputStream(ImageEncoder.encode(in, OutputFormat.PNG, 0.9f)));
        assertTrue(out.getColorModel().hasAlpha());
        for (int x = 0; x < 32; x++) {
            assertEquals(in.getRGB(x, 3), out.getRGB(x, 3));
        }
    }

    @Test
    void jpegIsLossyOpaqueAndAlphaIsFlattenedOnWhite() throws IOException {
        byte[] jpg = ImageEncoder.encode(ramp(true), OutputFormat.JPEG, 0.95f);
        assertEquals((byte) 0xFF, jpg[0]);
        assertEquals((byte) 0xD8, jpg[1]);
        BufferedImage out = ImageIO.read(new ByteArrayInputStream(jpg));
        assertFalse(out.getColorModel().hasAlpha());
        int transparentSide = out.getRGB(0, 8) & 0xFFFFFF; // alpha 0 -> white
        int opaqueSide = out.getRGB(31, 8) & 0xFFFFFF;
        assertTrue(((transparentSide >> 16) & 0xFF) > 240 && (transparentSide & 0xFF) > 240, "white: " + Integer.toHexString(transparentSide));
        assertTrue(Math.abs(((opaqueSide >> 16) & 0xFF) - 200) < 12, "opaque red kept: " + Integer.toHexString(opaqueSide));
    }

    @Test
    void jpegQualityChangesTheSize() {
        BufferedImage noisy = new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB);
        java.util.Random r = new java.util.Random(3);
        for (int y = 0; y < 64; y++) for (int x = 0; x < 64; x++) noisy.setRGB(x, y, r.nextInt(0xFFFFFF));
        assertTrue(ImageEncoder.encode(noisy, OutputFormat.JPEG, 0.95f).length
                > ImageEncoder.encode(noisy, OutputFormat.JPEG, 0.3f).length);
    }

    @Test
    void formatParsing() {
        assertEquals(OutputFormat.PNG, OutputFormat.parse(null));
        assertEquals(OutputFormat.PNG, OutputFormat.parse(" "));
        assertEquals(OutputFormat.JPEG, OutputFormat.parse("JPG"));
        assertEquals(OutputFormat.JPEG, OutputFormat.parse("jpeg"));
        assertEquals("jpg", OutputFormat.JPEG.extension);
        assertEquals("image/jpeg", OutputFormat.JPEG.contentType);
        assertThrows(IllegalArgumentException.class, () -> OutputFormat.parse("webp"));
        assertThrows(IllegalArgumentException.class, () -> OutputFormat.parse("tiff"));
    }
}
