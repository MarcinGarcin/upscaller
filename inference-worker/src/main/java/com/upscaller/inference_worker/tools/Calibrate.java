package com.upscaller.inference_worker.tools;

import ai.onnxruntime.OrtEnvironment;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.upscaller.inference_worker.config.WorkerProperties;
import com.upscaller.inference_worker.inference.BicubicUpscaleEngine;
import com.upscaller.inference_worker.inference.OnnxUpscaleEngine;
import com.upscaller.inference_worker.inference.UpscaleEngine;
import com.upscaller.inference_worker.model.ModelInfo;
import com.upscaller.inference_worker.model.ModelManifest;

import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/**
 * Cost-model calibration (T-106). Benchmarks every model of the manifest on this machine with the real
 * worker engines (same tiling/threads), fits {@code ms = a * MP + b} (least squares, MP = input megapixels)
 * on training sizes, validates on held-out sizes and writes {@code costA}/{@code costB}/{@code costError}
 * back into the manifest.
 *
 * <pre>
 * java -cp "target/classes:$(cat target/cp.txt)" com.upscaller.inference_worker.tools.Calibrate \
 *      --models-dir ../models [--threads 2] [--reps 2] [--only quality-x4,compact-x2]
 * </pre>
 */
public final class Calibrate {

    static final int[][] TRAIN = {{96, 96}, {192, 128}, {256, 256}, {384, 256}, {512, 384}};
    static final int[][] TEST = {{160, 160}, {320, 240}, {448, 448}};

    private Calibrate() {
    }

    public static void main(String[] args) throws Exception {
        String dir = "../models";
        int threads = 2;
        int reps = 2;
        List<String> only = new ArrayList<>();
        for (int i = 0; i < args.length - 1; i++) {
            switch (args[i]) {
                case "--models-dir" -> dir = args[i + 1];
                case "--threads" -> threads = Integer.parseInt(args[i + 1]);
                case "--reps" -> reps = Integer.parseInt(args[i + 1]);
                case "--only" -> only = Arrays.asList(args[i + 1].split(","));
                default -> {
                }
            }
        }
        ObjectMapper mapper = new ObjectMapper();
        File manifestFile = new File(dir, "manifest.json");
        ObjectNode root = (ObjectNode) mapper.readTree(manifestFile);
        ModelManifest manifest = mapper.treeToValue(root, ModelManifest.class);
        WorkerProperties props = new WorkerProperties();
        props.setModelsDir(dir);
        props.setIntraOpThreads(threads);

        ArrayNode nodes = (ArrayNode) root.get("models");
        for (int i = 0; i < manifest.models().size(); i++) {
            ModelInfo info = manifest.models().get(i);
            if (!only.isEmpty() && !info.matches(only)) {
                continue;
            }
            UpscaleEngine engine;
            if (info.isClassical()) {
                engine = new com.upscaller.inference_worker.inference.ClassicalUpscaleEngine(
                        com.upscaller.inference_worker.inference.ClassicalUpscaleEngine.Method.fromFamily(info.family()));
            } else {
                if (info.file() == null || !"fp32".equals(info.precision())) {
                    continue;
                }
                OnnxUpscaleEngine onnx = new OnnxUpscaleEngine(OrtEnvironment.getEnvironment(), props, info);
                onnx.init();
                if (!onnx.isLoaded()) {
                    continue;
                }
                engine = onnx;
            }
            System.out.printf("== %s (threads=%d)%n", info.id(), threads);
            engine.upscale(image(64, 64, 0), info.scale()); // warm-up (JIT, ORT arenas)

            double[][] train = measure(engine, info.scale(), TRAIN, reps);
            double[] fit = fit(train);
            double[][] test = measure(engine, info.scale(), TEST, reps);
            double err = meanAbsPctError(fit, test);
            System.out.printf("   ms = %.1f * MP + %.1f   held-out mean abs error %.1f%%%n", fit[0], fit[1], err * 100);

            ObjectNode n = (ObjectNode) nodes.get(i);
            n.put("costA", Math.round(fit[0] * 10) / 10.0);
            n.put("costB", Math.round(fit[1] * 10) / 10.0);
            n.put("costError", Math.round(err * 1000) / 1000.0);
            n.put("costThreads", threads);
        }
        mapper.writerWithDefaultPrettyPrinter().writeValue(manifestFile, root);
        System.out.println("Updated " + manifestFile);
    }

    /** @return rows {megapixels, median ms} */
    static double[][] measure(UpscaleEngine engine, int scale, int[][] sizes, int reps) {
        double[][] out = new double[sizes.length][2];
        for (int s = 0; s < sizes.length; s++) {
            BufferedImage img = image(sizes[s][0], sizes[s][1], s);
            double[] t = new double[reps];
            for (int r = 0; r < reps; r++) {
                long t0 = System.nanoTime();
                engine.upscale(img, scale);
                t[r] = (System.nanoTime() - t0) / 1e6;
            }
            Arrays.sort(t);
            out[s][0] = sizes[s][0] * (double) sizes[s][1] / 1e6;
            out[s][1] = t[reps / 2];
        }
        return out;
    }

    /** Ordinary least squares for y = a*x + b; returns {a, b} (b clamped to >= 0). */
    static double[] fit(double[][] pts) {
        double n = pts.length, sx = 0, sy = 0, sxx = 0, sxy = 0;
        for (double[] p : pts) {
            sx += p[0];
            sy += p[1];
            sxx += p[0] * p[0];
            sxy += p[0] * p[1];
        }
        double a = (n * sxy - sx * sy) / (n * sxx - sx * sx);
        double b = (sy - a * sx) / n;
        return new double[]{a, Math.max(0, b)};
    }

    static double meanAbsPctError(double[] fit, double[][] pts) {
        double e = 0;
        for (double[] p : pts) {
            double pred = fit[0] * p[0] + fit[1];
            e += Math.abs(pred - p[1]) / p[1];
        }
        return e / pts.length;
    }

    /** Photo-like synthetic content: smooth gradients + noise (runtime does not depend on content). */
    static BufferedImage image(int w, int h, long seed) {
        Random r = new Random(seed);
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int v = (int) (128 + 80 * Math.sin(x / 17.0) * Math.cos(y / 23.0)) + r.nextInt(16);
                v = Math.max(0, Math.min(255, v));
                img.setRGB(x, y, (v << 16) | ((255 - v) << 8) | (v / 2));
            }
        }
        return img;
    }
}
