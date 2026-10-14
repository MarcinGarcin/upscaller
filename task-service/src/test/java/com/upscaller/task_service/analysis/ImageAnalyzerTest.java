package com.upscaller.task_service.analysis;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class ImageAnalyzerTest {

    static BufferedImage img(int w, int h, java.util.function.IntBinaryOperator rgb) {
        BufferedImage b = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                b.setRGB(x, y, rgb.applyAsInt(x, y));
            }
        }
        return b;
    }

    static int gray(int v) {
        v = Math.max(0, Math.min(255, v));
        return (v << 16) | (v << 8) | v;
    }

    static ImageFeatures features(BufferedImage b) {
        return ImageAnalyzer.analyze(b, b, b.getWidth(), b.getHeight(), 1000, "png");
    }

    static byte[] encode(BufferedImage b, String fmt) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ImageIO.write(b, fmt, o);
        return o.toByteArray();
    }

    @Test
    void flatImage() {
        ImageFeatures f = features(img(128, 96, (x, y) -> 0x808080));
        assertEquals(0, f.edgeDensity());
        assertEquals(0, f.laplacianVariance(), 1e-9);
        assertEquals(0, f.entropy(), 1e-9);
        assertEquals(0, f.highFreqEnergy());
        assertEquals(1, f.uniqueColors());
        assertEquals(1.0, f.flatRegionRatio());
        assertEquals(0, f.noiseEstimate(), 1e-9);
        assertEquals(0, f.jpegBlockiness());
        assertEquals(128 * 96 / 1e6, f.megapixels(), 1e-12);
        assertEquals(128 / 96.0, f.aspectRatio(), 1e-12);
        assertEquals(1000.0 / (128 * 96), f.bytesPerPixel(), 1e-12);
        assertFalse(f.hasAlpha());
    }

    @Test
    void smoothGradientHasNoEdgesAndNoNoise() {
        ImageFeatures f = features(img(256, 64, (x, y) -> gray(x)));
        assertEquals(0, f.edgeDensity());
        assertEquals(0, f.noiseEstimate(), 0.2);
        assertEquals(0, f.laplacianVariance(), 0.1);
        assertEquals(8.0, f.entropy(), 0.05);
        assertEquals(0, f.jpegBlockiness(), 0.1);
    }

    @Test
    void whiteNoiseIsDetailedAndNoisy() {
        Random r = new Random(1);
        ImageFeatures f = features(img(128, 128, (x, y) -> gray(r.nextInt(256))));
        assertTrue(f.edgeDensity() > 0.5, "edge density " + f.edgeDensity());
        assertTrue(f.noiseEstimate() > 40, "noise " + f.noiseEstimate());
        assertTrue(f.entropy() > 7.9);
        assertTrue(f.highFreqEnergy() > 0.7, "hf " + f.highFreqEnergy());
        assertEquals(0, f.flatRegionRatio());
        assertTrue(f.laplacianVariance() > 10_000);
    }

    @Test
    void gaussianNoiseSigmaIsRecovered() {
        Random r = new Random(2);
        ImageFeatures f = features(img(256, 256, (x, y) -> gray((int) Math.round(128 + 10 * r.nextGaussian()))));
        assertEquals(10.0, f.noiseEstimate(), 1.5);
    }

    @Test
    void checkerboardHasStrongEdgesAndFlatBlocks() {
        ImageFeatures f = features(img(128, 128, (x, y) -> ((x / 8 + y / 8) % 2 == 0) ? 0xFFFFFF : 0));
        assertEquals(2, f.uniqueColors());
        assertEquals(1.0, f.flatRegionRatio());
        assertTrue(f.edgeDensity() > 0.3 && f.edgeDensity() < 0.6, "edges " + f.edgeDensity());
        assertEquals(1.0, f.entropy(), 1e-6);
        assertEquals(ImageAnalyzer.MAX_BLOCKINESS, f.jpegBlockiness(), "all discontinuities on the 8x8 grid");
    }

    @Test
    void lineArtLooksLikeIllustration() {
        ImageFeatures f = features(img(200, 200, (x, y) -> (x % 40 == 0 || y % 50 == 0) ? 0 : 0xFFFFFF));
        assertEquals(2, f.uniqueColors());
        assertTrue(f.flatRegionRatio() > 0.5, "flat " + f.flatRegionRatio());
        assertTrue(f.edgeDensity() > 0.02 && f.edgeDensity() < 0.2, "edges " + f.edgeDensity());
    }

    @Test
    void blockyImageHasHighBlockinessAndSmoothImageDoesNot() {
        Random r = new Random(3);
        int[] level = new int[64 * 64];
        for (int i = 0; i < level.length; i++) level[i] = 40 + r.nextInt(170);
        ImageFeatures blocky = features(img(64 * 8 / 4, 64 * 8 / 4, (x, y) -> gray(level[(y / 8) * 64 + x / 8])));
        assertTrue(blocky.jpegBlockiness() > 5);
        // slow sine: differences are equal everywhere, no grid
        ImageFeatures smooth = features(img(128, 128, (x, y) -> gray((int) (128 + 100 * Math.sin(x / 15.0)))));
        assertTrue(smooth.jpegBlockiness() < 0.5, "blockiness " + smooth.jpegBlockiness());
    }

    @Test
    void alphaIsDetectedAndCompositedOverWhite() {
        BufferedImage b = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
        ImageFeatures f = ImageAnalyzer.analyze(b, b, 32, 32, 10, "png");
        assertTrue(f.hasAlpha());
        assertEquals(1, f.uniqueColors() > 0 ? 1 : 0);
        assertEquals(255.0, ImageAnalyzer.luma(b)[0], 1e-3, "fully transparent = white");
    }

    @Test
    void analyzeBytesPngAndJpeg() throws IOException {
        BufferedImage b = img(300, 200, (x, y) -> gray((x * 3 + y) % 256));
        ImageAnalyzer a = new ImageAnalyzer();
        ImageFeatures png = a.analyze(encode(b, "png"), "png");
        assertEquals(300, png.width());
        assertEquals(200, png.height());
        assertEquals("png", png.format());
        ImageFeatures jpg = a.analyze(encode(b, "jpg"), "jpeg");
        assertEquals("jpeg", jpg.format());
        assertTrue(jpg.fileSizeBytes() > 0);
    }

    @Test
    void largeImageIsSubsampledButReportsOriginalGeometry() throws IOException {
        BufferedImage b = new BufferedImage(2400, 1800, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = b.createGraphics();
        g.setPaint(new java.awt.GradientPaint(0, 0, Color.RED, 2400, 1800, Color.BLUE));
        g.fillRect(0, 0, 2400, 1800);
        g.dispose();
        byte[] data = encode(b, "png");

        long t0 = System.nanoTime();
        ImageFeatures f = new ImageAnalyzer().analyze(data, "png");
        long ms = (System.nanoTime() - t0) / 1_000_000;

        assertEquals(2400, f.width());
        assertEquals(1800, f.height());
        assertEquals(4.32, f.megapixels(), 1e-9);
        assertTrue(f.edgeDensity() < 0.01);
        System.out.println("analysis of 4.3MP took " + ms + " ms");
    }

    @Test
    void undecodableDataGivesNull() {
        ImageAnalyzer a = new ImageAnalyzer();
        assertNull(a.analyze(new byte[]{1, 2, 3}, "png"));
        assertNull(a.analyze(new byte[0], "png"));
    }

    private static byte[] fixture(String name) throws IOException {
        try (java.io.InputStream in = ImageAnalyzerTest.class.getResourceAsStream("/images/" + name)) {
            assertNotNull(in, name);
            return in.readAllBytes();
        }
    }

    /** WebP and CMYK JPEG are not readable by the JDK; the TwelveMonkeys readers make the analysis work (T-023). */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"quad.webp,webp", "quad_cmyk.jpg,jpeg", "quad.jpg,jpeg"})
    void analysesWebpAndCmykJpeg(String file, String format) throws IOException {
        ImageFeatures f = new ImageAnalyzer().analyze(fixture(file), format);
        assertNotNull(f, file + " must be decodable for the analysis");
        assertEquals(16, f.width());
        assertEquals(8, f.height());
    }
}
