package com.upscaller.task_service.analysis;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Iterator;

@Slf4j
@Component
public class ImageAnalyzer {

    public static final int MAX_SIDE = 512;
    public static final int CROP = 256;
    public static final double EDGE_THRESHOLD = 100.0;
    public static final double FLAT_VARIANCE = 4.0;
    public static final double MAX_BLOCKINESS = 10.0;

    public ImageFeatures analyze(byte[] data, String format) {
        try (ImageInputStream iis = ImageIO.createImageInputStream(new ByteArrayInputStream(data))) {
            if (iis == null) {
                return null;
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
            if (!readers.hasNext()) {
                return null;
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(iis, false, true);
                int w = reader.getWidth(0);
                int h = reader.getHeight(0);
                if (w <= 0 || h <= 0) {
                    return null;
                }
                int sub = Math.max(1, (int) Math.ceil(Math.max(w, h) / (double) MAX_SIDE));
                ImageReadParam p = reader.getDefaultReadParam();
                p.setSourceSubsampling(sub, sub, 0, 0);
                BufferedImage analysis = reader.read(0, p);

                BufferedImage crop = analysis;
                if (sub > 1) {
                    int cw = Math.min(w, CROP);
                    int ch = Math.min(h, CROP);
                    int x0 = Math.max(0, ((w - cw) / 2) & ~7);
                    int y0 = Math.max(0, ((h - ch) / 2) & ~7);
                    ImageReadParam cp = reader.getDefaultReadParam();
                    cp.setSourceRegion(new Rectangle(x0, y0, cw, ch));
                    crop = reader.read(0, cp);
                }
                return analyze(analysis, crop, w, h, data.length, format);
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            log.debug("Image analysis failed: {}", e.toString());
            return null;
        }
    }

    public static ImageFeatures analyze(BufferedImage analysis, BufferedImage nativeCrop,
                                        int origWidth, int origHeight, long fileSizeBytes, String format) {
        double pixels = (double) origWidth * origHeight;
        float[] g = luma(analysis);
        int w = analysis.getWidth();
        int h = analysis.getHeight();
        float[] cg = nativeCrop == analysis ? g : luma(nativeCrop);
        int cw = nativeCrop.getWidth();
        int ch = nativeCrop.getHeight();

        return new ImageFeatures(
                origWidth, origHeight, pixels / 1e6, origWidth / (double) origHeight,
                fileSizeBytes, fileSizeBytes / pixels, format == null ? "unknown" : format,
                analysis.getColorModel().hasAlpha(),
                edgeDensity(g, w, h), laplacianVariance(g, w, h), entropy(g),
                highFreqEnergy(g, w, h), uniqueColors(analysis), flatRegionRatio(g, w, h),
                noise(cg, cw, ch), blockiness(cg, cw, ch));
    }

    public static float[] luma(BufferedImage img) {
        int w = img.getWidth();
        int h = img.getHeight();
        float[] out = new float[w * h];
        int[] row = new int[w];
        boolean alpha = img.getColorModel().hasAlpha();
        for (int y = 0; y < h; y++) {
            img.getRGB(0, y, w, 1, row, 0, w);
            for (int x = 0; x < w; x++) {
                int p = row[x];
                float r = (p >> 16) & 0xFF;
                float gr = (p >> 8) & 0xFF;
                float b = p & 0xFF;
                if (alpha) {
                    float a = (p >>> 24) / 255f;
                    r = r * a + 255 * (1 - a);
                    gr = gr * a + 255 * (1 - a);
                    b = b * a + 255 * (1 - a);
                }
                out[y * w + x] = 0.299f * r + 0.587f * gr + 0.114f * b;
            }
        }
        return out;
    }

    public static double edgeDensity(float[] g, int w, int h) {
        if (w < 3 || h < 3) {
            return 0;
        }
        long edges = 0;
        for (int y = 1; y < h - 1; y++) {
            for (int x = 1; x < w - 1; x++) {
                int i = y * w + x;
                float gx = -g[i - w - 1] + g[i - w + 1] - 2 * g[i - 1] + 2 * g[i + 1] - g[i + w - 1] + g[i + w + 1];
                float gy = -g[i - w - 1] - 2 * g[i - w] - g[i - w + 1] + g[i + w - 1] + 2 * g[i + w] + g[i + w + 1];
                if (Math.sqrt(gx * gx + gy * gy) > EDGE_THRESHOLD) {
                    edges++;
                }
            }
        }
        return edges / ((double) (w - 2) * (h - 2));
    }

    public static double laplacianVariance(float[] g, int w, int h) {
        if (w < 3 || h < 3) {
            return 0;
        }
        double sum = 0;
        double sumSq = 0;
        long n = 0;
        for (int y = 1; y < h - 1; y++) {
            for (int x = 1; x < w - 1; x++) {
                int i = y * w + x;
                double l = g[i - w] + g[i + w] + g[i - 1] + g[i + 1] - 4.0 * g[i];
                sum += l;
                sumSq += l * l;
                n++;
            }
        }
        double mean = sum / n;
        return sumSq / n - mean * mean;
    }

    public static double entropy(float[] g) {
        int[] hist = new int[256];
        for (float v : g) {
            hist[Math.min(255, Math.max(0, Math.round(v)))]++;
        }
        double h = 0;
        for (int c : hist) {
            if (c > 0) {
                double p = c / (double) g.length;
                h -= p * (Math.log(p) / Math.log(2));
            }
        }
        return h;
    }

    public static double highFreqEnergy(float[] g, int w, int h) {
        if (w < 3 || h < 3) {
            return 0;
        }
        double sum = 0;
        long count = 0;
        for (int y = 1; y < h - 1; y++) {
            for (int x = 1; x < w - 1; x++) {
                sum += g[y * w + x];
                count++;
            }
        }
        double mean = sum / count;
        double total = 0;
        double high = 0;
        for (int y = 1; y < h - 1; y++) {
            for (int x = 1; x < w - 1; x++) {
                int i = y * w + x;
                double blur = (g[i - w - 1] + g[i - w] + g[i - w + 1] + g[i - 1] + g[i] + g[i + 1]
                        + g[i + w - 1] + g[i + w] + g[i + w + 1]) / 9.0;
                high += (g[i] - blur) * (g[i] - blur);
                total += (g[i] - mean) * (g[i] - mean);
            }
        }
        return total <= 1e-9 ? 0 : Math.min(1.0, high / total);
    }

    public static int uniqueColors(BufferedImage img) {
        boolean[] seen = new boolean[1 << 15];
        int count = 0;
        int w = img.getWidth();
        int[] row = new int[w];
        for (int y = 0; y < img.getHeight(); y++) {
            img.getRGB(0, y, w, 1, row, 0, w);
            for (int x = 0; x < w; x++) {
                int p = row[x];
                int key = (((p >> 19) & 31) << 10) | (((p >> 11) & 31) << 5) | ((p >> 3) & 31);
                if (!seen[key]) {
                    seen[key] = true;
                    count++;
                }
            }
        }
        return count;
    }

    public static double flatRegionRatio(float[] g, int w, int h) {
        int bw = w / 8;
        int bh = h / 8;
        if (bw == 0 || bh == 0) {
            return 0;
        }
        int flat = 0;
        for (int by = 0; by < bh; by++) {
            for (int bx = 0; bx < bw; bx++) {
                double s = 0;
                double sq = 0;
                for (int j = 0; j < 8; j++) {
                    int o = (by * 8 + j) * w + bx * 8;
                    for (int i = 0; i < 8; i++) {
                        double v = g[o + i];
                        s += v;
                        sq += v * v;
                    }
                }
                double var = sq / 64 - (s / 64) * (s / 64);
                if (var <= FLAT_VARIANCE) {
                    flat++;
                }
            }
        }
        return flat / (double) (bw * bh);
    }

    public static double noise(float[] g, int w, int h) {
        if (w < 3 || h < 3) {
            return 0;
        }
        double sum = 0;
        for (int y = 1; y < h - 1; y++) {
            for (int x = 1; x < w - 1; x++) {
                int i = y * w + x;
                double r = g[i - w - 1] - 2 * g[i - w] + g[i - w + 1]
                        - 2 * g[i - 1] + 4 * g[i] - 2 * g[i + 1]
                        + g[i + w - 1] - 2 * g[i + w] + g[i + w + 1];
                sum += Math.abs(r);
            }
        }
        return Math.sqrt(Math.PI / 2) * sum / (6.0 * (double) (w - 2) * (h - 2));
    }

    public static double blockiness(float[] g, int w, int h) {
        if (w < 16 || h < 16) {
            return 0;
        }
        double bSum = 0;
        double aSum = 0;
        long bN = 0;
        long aN = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 1; x < w; x++) {
                double d = Math.abs(g[y * w + x] - g[y * w + x - 1]);
                if (x % 8 == 0) {
                    bSum += d;
                    bN++;
                } else {
                    aSum += d;
                    aN++;
                }
            }
        }
        for (int y = 1; y < h; y++) {
            for (int x = 0; x < w; x++) {
                double d = Math.abs(g[y * w + x] - g[(y - 1) * w + x]);
                if (y % 8 == 0) {
                    bSum += d;
                    bN++;
                } else {
                    aSum += d;
                    aN++;
                }
            }
        }
        double b = bSum / bN;
        double a = aSum / aN;
        if (b <= 1e-9) {
            return 0;
        }
        if (a <= 1e-9) {
            return MAX_BLOCKINESS;
        }
        return Math.min(MAX_BLOCKINESS, Math.max(0, b / a - 1));
    }
}