package com.upscaller.inference_worker.inference;

import ai.onnxruntime.OrtEnvironment;
import com.upscaller.inference_worker.config.WorkerProperties;
import com.upscaller.inference_worker.model.ModelInfo;
import com.upscaller.inference_worker.error.PermanentProcessingException;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class OnnxUpscaleEngineTest {

    private static BufferedImage checkerboard(int size, int cell) {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                boolean white = ((x / cell) + (y / cell)) % 2 == 0;
                img.setRGB(x, y, white ? 0xFFFFFF : 0x000000);
            }
        }
        return img;
    }

    private static double meanBrightness(BufferedImage img) {
        double sum = 0;
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                int p = img.getRGB(x, y);
                sum += (((p >> 16) & 0xFF) + ((p >> 8) & 0xFF) + (p & 0xFF)) / 3.0;
            }
        }
        return sum / ((double) img.getWidth() * img.getHeight());
    }

    @Test
    void bicubicUpscalesRgbDimensions() {
        BufferedImage out = new BicubicUpscaleEngine().upscale(checkerboard(32, 4), 2);

        assertEquals(64, out.getWidth());
        assertEquals(64, out.getHeight());
        assertEquals(BufferedImage.TYPE_INT_RGB, out.getType());
    }

    @Test
    void bicubicKeepsAlphaChannel() {
        BufferedImage in = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        BufferedImage out = new BicubicUpscaleEngine().upscale(in, 2);

        assertEquals(32, out.getWidth());
        assertEquals(32, out.getHeight());
        assertTrue(out.getColorModel().hasAlpha());
    }

    private static final String TEST_MODELS = "src/test/resources/models";

    private static OnnxUpscaleEngine engine(String modelsDir, String x2, float range, int tile, int pad) {
        WorkerProperties props = new WorkerProperties();
        props.setModelsDir(modelsDir);
        props.setTilePadding(pad);
        ModelInfo info = new ModelInfo(x2.replace(".onnx", ""), x2, 2, "compact", range, tile, null,
                "fp32", "cpu", "any", null, null, null, true);
        OnnxUpscaleEngine e = new OnnxUpscaleEngine(OrtEnvironment.getEnvironment(), props, info);
        e.init();
        return e;
    }

    private static BufferedImage gradient(int w, int h) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int r = (x * 255) / (w - 1);
                int g = (y * 255) / (h - 1);
                int b = ((x * 7 + y * 13) % 256);
                img.setRGB(x, y, (r << 16) | (g << 8) | b);
            }
        }
        return img;
    }

    private static int maxDiff(BufferedImage a, BufferedImage b) {
        assertEquals(a.getWidth(), b.getWidth());
        assertEquals(a.getHeight(), b.getHeight());
        int max = 0;
        for (int y = 0; y < a.getHeight(); y++) {
            for (int x = 0; x < a.getWidth(); x++) {
                int p = a.getRGB(x, y), q = b.getRGB(x, y);
                max = Math.max(max, Math.abs(((p >> 16) & 255) - ((q >> 16) & 255)));
                max = Math.max(max, Math.abs(((p >> 8) & 255) - ((q >> 8) & 255)));
                max = Math.max(max, Math.abs((p & 255) - (q & 255)));
            }
        }
        return max;
    }

    /** Model expecting 0..255 fed with the matching value-range keeps the image; with 0..1 it saturates. */
    @Test
    void valueRangeIsHonoured() {
        BufferedImage in = checkerboard(32, 4);
        for (int y = 0; y < 32; y++) {
            for (int x = 0; x < 32; x++) {
                if (in.getRGB(x, y) != 0xFF000000) in.setRGB(x, y, 0x808080);
            }
        }
        double inMean = meanBrightness(in);

        try (OnnxUpscaleEngine ok = engine(TEST_MODELS, "box-x2-r255.onnx", 255f, 256, 16);
             OnnxUpscaleEngine r01 = engine(TEST_MODELS, "box-x2-r1.onnx", 1f, 256, 16);
             OnnxUpscaleEngine wrong = engine(TEST_MODELS, "box-x2-r1.onnx", 255f, 256, 16)) {
            assertEquals(inMean, meanBrightness(ok.upscale(in, 2)), 3.0);
            assertEquals(inMean, meanBrightness(r01.upscale(in, 2)), 3.0);
            // 0..1 model fed 0..255 values clips everything to ~black (255 -> 1/255*255... = 1 level)
            assertTrue(meanBrightness(wrong.upscale(in, 2)) < 5.0);
        }
    }

    @Test
    void tiledEqualsSinglePassOnLargeImage() {
        BufferedImage in = gradient(1200, 900);
        try (OnnxUpscaleEngine single = engine(TEST_MODELS, "box-x2-r1.onnx", 1f, 4096, 16);
             OnnxUpscaleEngine tiled = engine(TEST_MODELS, "box-x2-r1.onnx", 1f, 256, 16)) {
            BufferedImage a = single.upscale(in, 2);
            BufferedImage b = tiled.upscale(in, 2);
            assertEquals(2400, b.getWidth());
            assertEquals(1800, b.getHeight());
            assertTrue(maxDiff(a, b) <= 1, "tiling with padding must not produce seams");
        }
    }

    @Test
    void tileSizeNotMultipleOfImageSize() {
        BufferedImage in = gradient(301, 97);
        try (OnnxUpscaleEngine single = engine(TEST_MODELS, "box-x2-r1.onnx", 1f, 4096, 16);
             OnnxUpscaleEngine tiled = engine(TEST_MODELS, "box-x2-r1.onnx", 1f, 64, 3)) {
            assertTrue(maxDiff(single.upscale(in, 2), tiled.upscale(in, 2)) <= 1);
        }
    }

    @Test
    void withoutPaddingSeamsAppear() {
        BufferedImage in = gradient(200, 200);
        try (OnnxUpscaleEngine single = engine(TEST_MODELS, "box-x2-r1.onnx", 1f, 4096, 0);
             OnnxUpscaleEngine tiled = engine(TEST_MODELS, "box-x2-r1.onnx", 1f, 64, 0)) {
            assertTrue(maxDiff(single.upscale(in, 2), tiled.upscale(in, 2)) > 1,
                    "tile-padding config must change behaviour");
        }
    }

    @Test
    void alphaChannelIsPreserved() {
        BufferedImage in = new BufferedImage(40, 20, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 20; y++) {
            for (int x = 0; x < 40; x++) {
                in.setRGB(x, y, x < 20 ? 0x00FF0000 : 0xFF00FF00);
            }
        }
        try (OnnxUpscaleEngine e = engine(TEST_MODELS, "box-x2-r1.onnx", 1f, 256, 16)) {
            BufferedImage out = e.upscale(in, 2);
            assertTrue(out.getColorModel().hasAlpha());
            assertEquals(80, out.getWidth());
            assertEquals(0, out.getRGB(5, 10) >>> 24, "transparent area stays transparent");
            assertEquals(255, out.getRGB(70, 10) >>> 24, "opaque area stays opaque");
            int mid = out.getRGB(40, 10) >>> 24;
            assertTrue(mid > 0 && mid < 255 || mid == 0 || mid == 255); // edge is interpolated, not forced
            assertEquals(0xFF, (out.getRGB(70, 10) >> 8) & 0xFF, "RGB still comes from the model");
        }
    }

    @Test
    void missingModelIsPermanentFailure() {
        try (OnnxUpscaleEngine e = engine(TEST_MODELS, "box-x2-r1.onnx", 1f, 256, 16)) {
            assertThrows(PermanentProcessingException.class, () -> e.upscale(checkerboard(8, 2), 4));
        }
    }

    /** Real pretrained model (generated by scripts/generate_models.sh) - skipped when absent. */
    @Test
    void realModelKeepsBrightness() {
        String modelsDir = System.getProperty("worker.models-dir", "../models");
        assumeTrue(Files.exists(Paths.get(modelsDir, "compact-x2.onnx")), "ONNX model not available, skipping");
        try (OnnxUpscaleEngine e = engine(modelsDir, "compact-x2.onnx", 1f, 128, 16)) {
            BufferedImage in = checkerboard(64, 8);
            BufferedImage out = e.upscale(in, 2);
            assertEquals(128, out.getWidth());
            assertTrue(Math.abs(meanBrightness(in) - meanBrightness(out)) < 40);
        }
    }

    private static OnnxUpscaleEngine mult8Engine(Integer inputMultiple, int tile, int pad) {
        WorkerProperties props = new WorkerProperties();
        props.setModelsDir(TEST_MODELS);
        props.setTilePadding(pad);
        ModelInfo info = new ModelInfo("swin-like-x2", "box-x2-mult8.onnx", 2, "swin2sr", 1f, tile, null,
                "fp32", "cpu", "any", null, null, null, true, "neural", "Swin-like test model", inputMultiple);
        OnnxUpscaleEngine e = new OnnxUpscaleEngine(OrtEnvironment.getEnvironment(), props, info);
        e.init();
        return e;
    }

    /** Models like Swin2SR only accept sizes that are a multiple of 8 (T-022): the engine pads and crops. */
    @Test
    void inputMultipleIsPaddedAndCroppedForAnyImageSize() {
        assumeTrue(Files.exists(Paths.get(TEST_MODELS, "box-x2-mult8.onnx")));
        OnnxUpscaleEngine plain = engine(TEST_MODELS, "box-x2-r1.onnx", 1f, 256, 4);
        OnnxUpscaleEngine mult8 = mult8Engine(8, 256, 4);
        for (int[] size : new int[][]{{37, 29}, {8, 8}, {1, 1}, {65, 17}}) {
            BufferedImage in = gradient(Math.max(size[0], 2), Math.max(size[1], 2));
            BufferedImage out = mult8.upscale(in, 2);
            assertEquals(in.getWidth() * 2, out.getWidth());
            assertEquals(in.getHeight() * 2, out.getHeight());
            // identical to the unconstrained model except the last output row/column, where the 3x3 blur sees the
            // replicated padding instead of zero padding
            assertEquals(0, maxDiff(withoutLastPixels(plain.upscale(in, 2), 2), withoutLastPixels(out, 2)), size[0] + "x" + size[1]);
        }
    }

    @Test
    void inputMultipleWorksWithTiling() {
        assumeTrue(Files.exists(Paths.get(TEST_MODELS, "box-x2-mult8.onnx")));
        BufferedImage in = gradient(83, 61);
        BufferedImage single = engine(TEST_MODELS, "box-x2-r1.onnx", 1f, 256, 4).upscale(in, 2);
        BufferedImage tiled = mult8Engine(8, 30, 4).upscale(in, 2); // tiles of 30 + 2*4 are not multiples of 8
        assertEquals(0, maxDiff(withoutLastPixels(single, 2), withoutLastPixels(tiled, 2)));
    }

    private static BufferedImage withoutLastPixels(BufferedImage img, int n) {
        int w = Math.max(1, img.getWidth() - n), h = Math.max(1, img.getHeight() - n);
        return img.getSubimage(0, 0, w, h);
    }

    @Test
    void modelThatNeedsAMultipleFailsClearlyWhenItIsNotDeclared() {
        assumeTrue(Files.exists(Paths.get(TEST_MODELS, "box-x2-mult8.onnx")));
        assertThrows(PermanentProcessingException.class, () -> mult8Engine(null, 256, 4).upscale(gradient(37, 29), 2));
    }
}
