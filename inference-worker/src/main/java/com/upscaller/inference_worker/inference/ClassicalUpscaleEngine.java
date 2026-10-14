package com.upscaller.inference_worker.inference;

import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Classical (non-neural) resampling: nearest neighbour, bilinear, bicubic (Keys, a = -0.5) and Lanczos-3.
 *
 * <p>Separable two-pass implementation (horizontal, then vertical) with the pixel-centre convention
 * {@code src = (dst + 0.5) / scale}, kernel taps clipped at the image border with the remaining weights
 * renormalised, 22-bit fixed-point weights and an 8-bit intermediate. This is the algorithm of Pillow's
 * {@code Image.resize}, so results are directly comparable with (and verified against) the Python reference used
 * in the research layer. Colour is interpolated premultiplied by alpha so transparent pixels do not bleed.
 *
 * <p>Memory: the input is read row by row and only the few horizontally resampled rows needed by the
 * vertical kernel are kept, so a 100 MP result needs no intermediate image.
 */
public class ClassicalUpscaleEngine implements UpscaleEngine {

    public enum Method {
        NEAREST(0.5), BILINEAR(1), BICUBIC(2), LANCZOS(3);

        final double support;

        Method(double support) {
            this.support = support;
        }

        double kernel(double x) {
            x = Math.abs(x);
            switch (this) {
                case BILINEAR:
                    return x < 1 ? 1 - x : 0;
                case BICUBIC: {
                    final double a = -0.5;
                    if (x < 1) {
                        return ((a + 2) * x - (a + 3)) * x * x + 1;
                    }
                    if (x < 2) {
                        return (((x - 5) * x + 8) * x - 4) * a;
                    }
                    return 0;
                }
                case LANCZOS:
                    if (x >= 3) {
                        return 0;
                    }
                    return sinc(x) * sinc(x / 3);
                default:
                    return x < 0.5 ? 1 : 0;
            }
        }

        private static double sinc(double x) {
            if (x == 0) {
                return 1;
            }
            double px = Math.PI * x;
            return Math.sin(px) / px;
        }

        public static Method fromFamily(String family) {
            if (family == null) {
                throw new IllegalArgumentException("family is null");
            }
            return switch (family.toLowerCase(Locale.ROOT)) {
                case "nearest" -> NEAREST;
                case "bilinear" -> BILINEAR;
                case "bicubic" -> BICUBIC;
                case "lanczos" -> LANCZOS;
                default -> throw new IllegalArgumentException("Not a classical family: " + family);
            };
        }
    }

    private static final int PRECISION_BITS = 22;

    private final Method method;

    public ClassicalUpscaleEngine(Method method) {
        this.method = method;
    }

    public Method method() {
        return method;
    }

    /** Per-output-index source window and fixed-point weights. */
    private static final class Axis {
        final int[] start;
        final int[] count;
        final int[][] weights;

        Axis(int n) {
            start = new int[n];
            count = new int[n];
            weights = new int[n][];
        }
    }

    private Axis axis(int inSize, int outSize) {
        Axis ax = new Axis(outSize);
        double scale = (double) inSize / outSize;
        double support = method.support;
        for (int o = 0; o < outSize; o++) {
            if (method == Method.NEAREST) {
                ax.start[o] = Math.min(inSize - 1, (int) Math.floor((o + 0.5) * scale));
                ax.count[o] = 1;
                ax.weights[o] = new int[]{1 << PRECISION_BITS};
                continue;
            }
            double center = (o + 0.5) * scale;
            int min = Math.max(0, (int) (center - support + 0.5));
            int max = Math.min(inSize, (int) (center + support + 0.5));
            int n = max - min;
            double[] w = new double[n];
            double sum = 0;
            for (int i = 0; i < n; i++) {
                w[i] = method.kernel(i + min - center + 0.5);
                sum += w[i];
            }
            int[] fixed = new int[n];
            for (int i = 0; i < n; i++) {
                double v = (sum != 0 ? w[i] / sum : 0) * (1 << PRECISION_BITS);
                fixed[i] = (int) (v < 0 ? v - 0.5 : v + 0.5); // round half away from zero (as Pillow)
            }
            ax.start[o] = min;
            ax.count[o] = n;
            ax.weights[o] = fixed;
        }
        return ax;
    }

    @Override
    public BufferedImage upscale(BufferedImage src, int scaleFactor) {
        if (scaleFactor < 1) {
            throw new IllegalArgumentException("scaleFactor must be >= 1");
        }
        final int w = src.getWidth();
        final int h = src.getHeight();
        final int ow = w * scaleFactor;
        final int oh = h * scaleFactor;
        final boolean alpha = src.getColorModel().hasAlpha();
        BufferedImage out = new BufferedImage(ow, oh, alpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);

        Axis xs = axis(w, ow);
        Axis ys = axis(h, oh);

        int[] srcRow = new int[w];
        int[] outRow = new int[ow];
        // horizontally resampled rows (premultiplied, packed ARGB), kept while still needed by the vertical kernel
        Map<Integer, int[]> rows = new HashMap<>();

        for (int y = 0; y < oh; y++) {
            int first = ys.start[y];
            int last = first + ys.count[y] - 1;
            rows.keySet().removeIf(k -> k < first);
            for (int sy = first; sy <= last; sy++) {
                if (!rows.containsKey(sy)) {
                    src.getRGB(0, sy, w, 1, srcRow, 0, w);
                    rows.put(sy, horizontal(srcRow, xs, ow, alpha));
                }
            }
            vertical(rows, ys, y, outRow, ow, alpha);
            out.setRGB(0, y, ow, 1, outRow, 0, ow);
        }
        return out;
    }

    private int[] horizontal(int[] srcRow, Axis xs, int ow, boolean alpha) {
        int[] res = new int[ow];
        if (method == Method.NEAREST) {
            for (int x = 0; x < ow; x++) {
                res[x] = alpha ? srcRow[xs.start[x]] : srcRow[xs.start[x]] | 0xFF000000;
            }
            return res;
        }
        // premultiplied copy of the source row
        int[] p = srcRow;
        if (alpha) {
            p = new int[srcRow.length];
            for (int i = 0; i < p.length; i++) {
                p[i] = premultiply(srcRow[i]);
            }
        }
        final int half = 1 << (PRECISION_BITS - 1);
        for (int x = 0; x < ow; x++) {
            int s = xs.start[x];
            int[] wt = xs.weights[x];
            long a = half, r = half, g = half, b = half;
            for (int k = 0; k < wt.length; k++) {
                int px = p[s + k];
                int wk = wt[k];
                a += (long) (px >>> 24) * wk;
                r += (long) ((px >> 16) & 0xFF) * wk;
                g += (long) ((px >> 8) & 0xFF) * wk;
                b += (long) (px & 0xFF) * wk;
            }
            res[x] = (alpha ? clip(a) << 24 : 0xFF000000) | clip(r) << 16 | clip(g) << 8 | clip(b);
        }
        return res;
    }

    private void vertical(Map<Integer, int[]> rows, Axis ys, int y, int[] outRow, int ow, boolean alpha) {
        int s = ys.start[y];
        int[] wt = ys.weights[y];
        if (method == Method.NEAREST) {
            System.arraycopy(rows.get(s), 0, outRow, 0, ow);
            return;
        }
        int[][] r = new int[wt.length][];
        for (int k = 0; k < wt.length; k++) {
            r[k] = rows.get(s + k);
        }
        final int half = 1 << (PRECISION_BITS - 1);
        for (int x = 0; x < ow; x++) {
            long a = half, rr = half, g = half, b = half;
            for (int k = 0; k < wt.length; k++) {
                int px = r[k][x];
                int wk = wt[k];
                a += (long) (px >>> 24) * wk;
                rr += (long) ((px >> 16) & 0xFF) * wk;
                g += (long) ((px >> 8) & 0xFF) * wk;
                b += (long) (px & 0xFF) * wk;
            }
            if (alpha) {
                int av = clip(a);
                outRow[x] = unpremultiply(av, clip(rr), clip(g), clip(b));
            } else {
                outRow[x] = 0xFF000000 | clip(rr) << 16 | clip(g) << 8 | clip(b);
            }
        }
    }

    private static int clip(long acc) {
        long v = acc >> PRECISION_BITS;
        return v < 0 ? 0 : (v > 255 ? 255 : (int) v);
    }

    private static int premultiply(int argb) {
        int a = argb >>> 24;
        if (a == 255) {
            return argb;
        }
        int r = mul255((argb >> 16) & 0xFF, a);
        int g = mul255((argb >> 8) & 0xFF, a);
        int b = mul255(argb & 0xFF, a);
        return a << 24 | r << 16 | g << 8 | b;
    }

    private static int mul255(int c, int a) {
        int t = c * a + 128;
        return ((t >> 8) + t) >> 8;
    }

    private static int unpremultiply(int a, int r, int g, int b) {
        if (a == 0) {
            return 0;
        }
        if (a < 255) {
            r = Math.min(255, (r * 255 + a / 2) / a);
            g = Math.min(255, (g * 255 + a / 2) / a);
            b = Math.min(255, (b * 255 + a / 2) / a);
        }
        return a << 24 | r << 16 | g << 8 | b;
    }
}
