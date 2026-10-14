package com.upscaller.inference_worker.inference;

import com.upscaller.inference_worker.inference.ClassicalUpscaleEngine.Method;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;

import static org.junit.jupiter.api.Assertions.*;

/** The reference files under test/resources/resample are produced by Pillow (scripts/make_resample_fixtures.py). */
class ClassicalUpscaleEngineTest {

    static BufferedImage load(String name) throws IOException {
        try (InputStream in = ClassicalUpscaleEngineTest.class.getResourceAsStream("/resample/" + name)) {
            assertNotNull(in, name);
            return ImageIO.read(in);
        }
    }

    static BufferedImage as(BufferedImage src, int type) {
        BufferedImage b = new BufferedImage(src.getWidth(), src.getHeight(), type);
        b.getGraphics().drawImage(src, 0, 0, null);
        return b;
    }

    /** max abs difference per channel over all pixels */
    static int maxDiff(BufferedImage a, BufferedImage b, boolean withAlpha) {
        assertEquals(a.getWidth(), b.getWidth());
        assertEquals(a.getHeight(), b.getHeight());
        int max = 0;
        for (int y = 0; y < a.getHeight(); y++) {
            for (int x = 0; x < a.getWidth(); x++) {
                int p = a.getRGB(x, y), q = b.getRGB(x, y);
                for (int shift = withAlpha ? 24 : 16; shift >= 0; shift -= 8) {
                    max = Math.max(max, Math.abs(((p >> shift) & 0xFF) - ((q >> shift) & 0xFF)));
                }
            }
        }
        return max;
    }

    @ParameterizedTest
    @EnumSource(Method.class)
    void rgbMatchesPillowExactly(Method m) throws IOException {
        BufferedImage in = as(load("in_rgb.png"), BufferedImage.TYPE_INT_RGB);
        for (int s : new int[]{2, 4}) {
            BufferedImage out = new ClassicalUpscaleEngine(m).upscale(in, s);
            BufferedImage ref = load("rgb_" + m.name().toLowerCase() + "_x" + s + ".png");
            assertEquals(in.getWidth() * s, out.getWidth());
            assertEquals(BufferedImage.TYPE_INT_RGB, out.getType());
            assertEquals(0, maxDiff(out, ref, false), m + " x" + s);
        }
    }

    @ParameterizedTest
    @EnumSource(Method.class)
    void rgbaMatchesPillowWithinRounding(Method m) throws IOException {
        BufferedImage in = as(load("in_rgba.png"), BufferedImage.TYPE_INT_ARGB);
        for (int s : new int[]{2, 4}) {
            BufferedImage out = new ClassicalUpscaleEngine(m).upscale(in, s);
            BufferedImage ref = load("rgba_" + m.name().toLowerCase() + "_x" + s + ".png");
            assertEquals(BufferedImage.TYPE_INT_ARGB, out.getType());
            // alpha is exact; colour of semi-transparent pixels differs by the un-premultiply rounding only
            int d = maxDiff(out, as(ref, BufferedImage.TYPE_INT_ARGB), true);
            assertTrue(d <= 4, m + " x" + s + " diff " + d);
        }
    }

    @Test
    void bicubicEngineIsTheBicubicClassicalEngine() {
        assertInstanceOf(ClassicalUpscaleEngine.class, new BicubicUpscaleEngine());
        assertEquals(Method.BICUBIC, new BicubicUpscaleEngine().method());
    }

    @Test
    void nearestReplicatesPixels() {
        BufferedImage in = new BufferedImage(2, 1, BufferedImage.TYPE_INT_RGB);
        in.setRGB(0, 0, 0xFF102030);
        in.setRGB(1, 0, 0xFFA0B0C0);
        BufferedImage out = new ClassicalUpscaleEngine(Method.NEAREST).upscale(in, 4);
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 8; x++) {
                assertEquals(x < 4 ? 0xFF102030 : 0xFFA0B0C0, out.getRGB(x, y));
            }
        }
    }

    @ParameterizedTest
    @EnumSource(value = Method.class, names = {"BILINEAR", "BICUBIC", "LANCZOS"})
    void flatImagesStayFlat(Method m) {
        BufferedImage in = new BufferedImage(5, 5, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 5; y++) {
            for (int x = 0; x < 5; x++) {
                in.setRGB(x, y, 0xFF336699);
            }
        }
        BufferedImage out = new ClassicalUpscaleEngine(m).upscale(in, 2);
        for (int y = 0; y < out.getHeight(); y++) {
            for (int x = 0; x < out.getWidth(); x++) {
                assertEquals(0xFF336699, out.getRGB(x, y), m + " at " + x + "," + y);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void singlePixelAndOddScales(int scale) {
        BufferedImage in = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB);
        in.setRGB(0, 0, 0xFFFF8000);
        for (Method m : Method.values()) {
            BufferedImage out = new ClassicalUpscaleEngine(m).upscale(in, scale);
            assertEquals(scale, out.getWidth());
            assertEquals(0xFFFF8000, out.getRGB(scale - 1, scale - 1), m.name());
        }
    }

    @Test
    void transparentPixelsDoNotBleedColour() {
        // opaque red | fully transparent green: premultiplied interpolation keeps the red side red
        BufferedImage in = new BufferedImage(2, 1, BufferedImage.TYPE_INT_ARGB);
        in.setRGB(0, 0, 0xFFFF0000);
        in.setRGB(1, 0, 0x0000FF00);
        BufferedImage out = new ClassicalUpscaleEngine(Method.BILINEAR).upscale(in, 4);
        for (int x = 0; x < out.getWidth(); x++) {
            int p = out.getRGB(x, 0);
            if ((p >>> 24) > 0) {
                assertEquals(0xFF0000, p & 0xFFFFFF, "colour at x=" + x);
            }
        }
    }

    @Test
    void sharpKernelsOvershootButAreClamped() {
        BufferedImage in = new BufferedImage(8, 1, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < 8; x++) {
            in.setRGB(x, 0, x < 4 ? 0xFF000000 : 0xFFFFFFFF);
        }
        BufferedImage out = new ClassicalUpscaleEngine(Method.LANCZOS).upscale(in, 4);
        for (int x = 0; x < out.getWidth(); x++) {
            int v = out.getRGB(x, 0) & 0xFF;
            assertTrue(v >= 0 && v <= 255);
        }
        assertEquals(0, out.getRGB(0, 0) & 0xFF);
        assertEquals(255, out.getRGB(out.getWidth() - 1, 0) & 0xFF);
    }

    @Test
    void familyMapping() {
        assertEquals(Method.LANCZOS, Method.fromFamily("Lanczos"));
        assertThrows(IllegalArgumentException.class, () -> Method.fromFamily("compact"));
        assertThrows(IllegalArgumentException.class, () -> Method.fromFamily(null));
    }

    @Test
    void worksOnNonIntBackedImages() {
        BufferedImage in = new BufferedImage(3, 3, BufferedImage.TYPE_3BYTE_BGR);
        in.setRGB(1, 1, 0xFF808080);
        BufferedImage out = new ClassicalUpscaleEngine(Method.BICUBIC).upscale(in, 2);
        assertEquals(6, out.getWidth());
    }
}
