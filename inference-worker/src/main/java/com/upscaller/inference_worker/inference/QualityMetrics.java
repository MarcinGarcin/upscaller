package com.upscaller.inference_worker.inference;

import com.upscaller.inference_worker.dto.QualityReport;

import java.awt.image.BufferedImage;

/**
 * Full-reference (vs. bicubic, and vs. ground truth if available), round-trip,
 * and no-reference quality metrics on the luma channel (T-109, TH-06, TH-08).
 * <ul>
 *   <li>PSNR = 10·log10(255² / MSE), capped at {@link #MAX_DB} for identical images.</li>
 *   <li>SSIM = mean over 8x8 windows (stride 4) of
 *       ((2μxμy+C1)(2σxy+C2)) / ((μx²+μy²+C1)(σx²+σy²+C2)), C1=(0.01·255)², C2=(0.03·255)².</li>
 *   <li>Round trip: the result is box-averaged by the scale factor back to input size and compared to the input.</li>
 *   <li>Reference: PSNR and SSIM computed against the original high-resolution reference image.</li>
 *   <li>No-reference: output Laplacian variance (sharpness), edge density, and noise estimate.</li>
 * </ul>
 */
public final class QualityMetrics {

    public static final double MAX_DB = 100.0;
    private static final double C1 = Math.pow(0.01 * 255, 2);
    private static final double C2 = Math.pow(0.03 * 255, 2);
    private static final double EDGE_THRESHOLD = 100.0;

    private QualityMetrics() {
    }

    public static QualityReport compute(BufferedImage input, BufferedImage result, int scale, BufferedImage bicubicBaseline) {
        return compute(input, result, scale, bicubicBaseline, null);
    }

    public static QualityReport compute(BufferedImage input, BufferedImage result, int scale, BufferedImage bicubicBaseline, BufferedImage reference) {
        float[] resLuma = luma(result);
        float[] bicLuma = luma(bicubicBaseline);
        int ow = result.getWidth();
        int oh = result.getHeight();
        float[] down = boxDownscale(resLuma, ow, oh, scale);
        float[] inLuma = luma(input);
        int iw = input.getWidth();
        int ih = input.getHeight();

        Double psnrRef = null;
        Double ssimRef = null;
        if (reference != null) {
            float[] refLuma = luma(reference);
            if (reference.getWidth() == ow && reference.getHeight() == oh) {
                psnrRef = round(psnr(resLuma, refLuma));
                ssimRef = round(ssim(resLuma, refLuma, ow, oh));
            }
        }

        double lapVar = round(laplacianVariance(resLuma, ow, oh));
        double edgeDen = round(edgeDensity(resLuma, ow, oh));
        double noiseEst = round(noise(resLuma, ow, oh));

        return QualityReport.builder()
                .psnrVsBicubic(round(psnr(resLuma, bicLuma)))
                .ssimVsBicubic(round(ssim(resLuma, bicLuma, ow, oh)))
                .psnrRoundTrip(round(psnr(down, inLuma)))
                .ssimRoundTrip(round(ssim(down, inLuma, iw, ih)))
                .psnrVsReference(psnrRef)
                .ssimVsReference(ssimRef)
                .outputLaplacianVariance(lapVar)
                .outputEdgeDensity(edgeDen)
                .outputNoiseEstimate(noiseEst)
                .build();
    }

    private static double round(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }

    public static float[] luma(BufferedImage img) {
        int w = img.getWidth();
        int h = img.getHeight();
        float[] out = new float[w * h];
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            img.getRGB(0, y, w, 1, row, 0, w);
            for (int x = 0; x < w; x++) {
                int p = row[x];
                out[y * w + x] = 0.299f * ((p >> 16) & 0xFF) + 0.587f * ((p >> 8) & 0xFF) + 0.114f * (p & 0xFF);
            }
        }
        return out;
    }

    public static float[] boxDownscale(float[] src, int w, int h, int k) {
        int nw = w / k;
        int nh = h / k;
        float[] out = new float[nw * nh];
        float inv = 1f / (k * k);
        for (int y = 0; y < nh; y++) {
            for (int x = 0; x < nw; x++) {
                float s = 0;
                for (int j = 0; j < k; j++) {
                    for (int i = 0; i < k; i++) {
                        s += src[(y * k + j) * w + x * k + i];
                    }
                }
                out[y * nw + x] = s * inv;
            }
        }
        return out;
    }

    public static double psnr(float[] a, float[] b) {
        double mse = 0;
        for (int i = 0; i < a.length; i++) {
            double d = a[i] - b[i];
            mse += d * d;
        }
        mse /= a.length;
        if (mse <= 1e-12) {
            return MAX_DB;
        }
        return Math.min(MAX_DB, 10 * Math.log10(255.0 * 255.0 / mse));
    }

    public static double ssim(float[] a, float[] b, int w, int h) {
        final int win = 8;
        final int stride = 4;
        if (w < win || h < win) {
            return a.length == 0 ? 1.0 : (psnr(a, b) >= MAX_DB ? 1.0 : ssimGlobal(a, b));
        }
        double total = 0;
        long n = 0;
        for (int y = 0; y + win <= h; y += stride) {
            for (int x = 0; x + win <= w; x += stride) {
                double ma = 0, mb = 0;
                for (int j = 0; j < win; j++) {
                    int o = (y + j) * w + x;
                    for (int i = 0; i < win; i++) {
                        ma += a[o + i];
                        mb += b[o + i];
                    }
                }
                ma /= win * win;
                mb /= win * win;
                double va = 0, vb = 0, cov = 0;
                for (int j = 0; j < win; j++) {
                    int o = (y + j) * w + x;
                    for (int i = 0; i < win; i++) {
                        double da = a[o + i] - ma;
                        double db = b[o + i] - mb;
                        va += da * da;
                        vb += db * db;
                        cov += da * db;
                    }
                }
                int cnt = win * win - 1;
                va /= cnt;
                vb /= cnt;
                cov /= cnt;
                total += ((2 * ma * mb + C1) * (2 * cov + C2)) / ((ma * ma + mb * mb + C1) * (va + vb + C2));
                n++;
            }
        }
        return n == 0 ? 1.0 : total / n;
    }

    private static double ssimGlobal(float[] a, float[] b) {
        double ma = 0, mb = 0;
        for (int i = 0; i < a.length; i++) {
            ma += a[i];
            mb += b[i];
        }
        ma /= a.length;
        mb /= a.length;
        double va = 0, vb = 0, cov = 0;
        for (int i = 0; i < a.length; i++) {
            va += (a[i] - ma) * (a[i] - ma);
            vb += (b[i] - mb) * (b[i] - mb);
            cov += (a[i] - ma) * (b[i] - mb);
        }
        int cnt = Math.max(1, a.length - 1);
        va /= cnt;
        vb /= cnt;
        cov /= cnt;
        return ((2 * ma * mb + C1) * (2 * cov + C2)) / ((ma * ma + mb * mb + C1) * (va + vb + C2));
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
}
