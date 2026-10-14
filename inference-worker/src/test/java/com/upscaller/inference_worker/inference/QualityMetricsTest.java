package com.upscaller.inference_worker.inference;

import com.upscaller.inference_worker.dto.QualityReport;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class QualityMetricsTest {

    static BufferedImage noise(int w, int h, long seed) {
        Random r = new Random(seed);
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int v = r.nextInt(256);
                img.setRGB(x, y, (v << 16) | (v << 8) | v);
            }
        }
        return img;
    }

    @Test
    void identicalImagesGiveMaxPsnrAndUnitSsim() {
        BufferedImage in = noise(32, 32, 1);
        float[] l = QualityMetrics.luma(in);
        assertEquals(QualityMetrics.MAX_DB, QualityMetrics.psnr(l, l));
        assertEquals(1.0, QualityMetrics.ssim(l, l, 32, 32), 1e-9);
    }

    @Test
    void differentImagesScoreLower() {
        float[] a = QualityMetrics.luma(noise(32, 32, 1));
        float[] b = QualityMetrics.luma(noise(32, 32, 2));
        assertTrue(QualityMetrics.psnr(a, b) < 15);
        assertTrue(QualityMetrics.ssim(a, b, 32, 32) < 0.2);
    }

    @Test
    void psnrKnownValue() {
        // constant offset of 10 -> MSE 100 -> 10*log10(65025/100) = 28.13 dB
        float[] a = new float[64];
        float[] b = new float[64];
        java.util.Arrays.fill(b, 10f);
        assertEquals(28.1308, QualityMetrics.psnr(a, b), 1e-3);
    }

    @Test
    void roundTripOfBicubicOutputIsCloseToInput() {
        BufferedImage in = noise(32, 32, 3);
        BufferedImage bic = new BicubicUpscaleEngine().upscale(in, 2);
        QualityReport r = QualityMetrics.compute(in, bic, 2, bic);
        assertEquals(QualityMetrics.MAX_DB, r.getPsnrVsBicubic());
        assertEquals(1.0, r.getSsimVsBicubic(), 1e-9);
        assertTrue(r.getPsnrRoundTrip() > 15);
        assertTrue(r.getSsimRoundTrip() > 0.3 && r.getSsimRoundTrip() <= 1.0);
    }

    @Test
    void boxDownscaleAverages() {
        float[] d = QualityMetrics.boxDownscale(new float[]{0, 10, 20, 30}, 2, 2, 2);
        assertArrayEquals(new float[]{15f}, d);
    }

    @Test
    void tinyImagesUseGlobalSsim() {
        float[] a = {1, 2, 3, 4};
        assertEquals(1.0, QualityMetrics.ssim(a, a, 2, 2), 1e-9);
    }
}
