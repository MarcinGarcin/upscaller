package com.upscaller.inference_worker.inference;

import ai.onnxruntime.NodeInfo;
import ai.onnxruntime.OnnxJavaType;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import ai.onnxruntime.TensorInfo;
import com.upscaller.inference_worker.config.WorkerProperties;
import com.upscaller.inference_worker.error.PermanentProcessingException;
import com.upscaller.inference_worker.model.ModelInfo;

import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;

/** ONNX Runtime engine for exactly one model of the manifest. Created and owned by {@code ModelRegistry}. */
public class OnnxUpscaleEngine implements UpscaleEngine, AutoCloseable {

    private final OrtEnvironment env;
    private final WorkerProperties props;
    private final ModelInfo info;
    private OrtSession session;

    public OnnxUpscaleEngine(OrtEnvironment env, WorkerProperties props, ModelInfo info) {
        this.env = env;
        this.props = props;
        this.info = info;
    }

    public ModelInfo info() {
        return info;
    }

    /** Loads the session; a missing file leaves the engine unloaded ({@link #isLoaded()} == false). */
    public void init() {
        Path path = Paths.get(props.getModelsDir(), info.file());
        if (!Files.exists(path)) {
            return;
        }
        try {
            OrtSession.SessionOptions opts = new OrtSession.SessionOptions();
            if (props.getIntraOpThreads() > 0) {
                opts.setIntraOpNumThreads(props.getIntraOpThreads());
            }
            if (props.getInterOpThreads() > 0) {
                opts.setInterOpNumThreads(props.getInterOpThreads());
            }
            opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
            session = env.createSession(path.toString(), opts);
        } catch (OrtException e) {
            throw new IllegalStateException("Failed to load ONNX model " + info.id(), e);
        }
    }

    public boolean isLoaded() {
        return session != null;
    }

    @Override
    public BufferedImage upscale(BufferedImage src, int scaleFactor) {
        if (session == null) {
            throw new PermanentProcessingException("ONNX model not loaded: " + info.id());
        }
        if (scaleFactor != info.scale()) {
            throw new PermanentProcessingException("Model " + info.id() + " is x" + info.scale()
                    + ", requested x" + scaleFactor);
        }
        if (info.rangeOr(props.getValueRange()) <= 0) {
            throw new PermanentProcessingException("worker.value-range must be > 0");
        }
        if (props.getTilePadding() < 0) {
            throw new PermanentProcessingException("worker.tile-padding must be >= 0");
        }

        ModelIo io = describe(session);
        // A model with fixed spatial input dimensions dictates the tile size.
        int tile = io.fixedHeight > 0 && io.fixedWidth > 0 ? Math.min(io.fixedHeight, io.fixedWidth) : info.tileOr(props.getTileSize());
        if (tile <= 0) {
            throw new PermanentProcessingException("worker.tile-size must be > 0");
        }
        int pad = props.getTilePadding();
        if (io.fixedHeight > 0 && io.fixedWidth > 0) {
            pad = Math.min(pad, (tile - 1) / 2);
            tile = tile - 2 * pad; // core size such that core + padding fits the fixed input
            if (tile <= 0) {
                throw new PermanentProcessingException("Fixed model input too small for tile-padding");
            }
        }
        return upscaleTiled(src, session, io, scaleFactor, tile, pad);
    }

    /**
     * Tiled inference: every core tile is cropped with a padding margin (clamped at image borders),
     * the margin is removed from the output ({@code pad * scale}) and the core is written to the result.
     * A single pass is just the special case of one tile.
     */
    private BufferedImage upscaleTiled(BufferedImage src, OrtSession session, ModelIo io,
                                       int scale, int tile, int pad) {
        final int width = src.getWidth();
        final int height = src.getHeight();
        final boolean hasAlpha = src.getColorModel().hasAlpha();
        final float range = info.rangeOr(props.getValueRange());

        BufferedImage result = new BufferedImage(width * scale, height * scale,
                hasAlpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);

        // Buffers reused for every tile.
        // Some architectures (Swin transformers: window 8) only accept sizes that are a multiple of N: the region
        // is extended by edge replication and the extra output rows/columns are simply never copied.
        final int mult = info.multiple();
        int maxInW = Math.max(io.fixedWidth, roundUp(Math.min(width, tile + 2 * pad), mult));
        int maxInH = Math.max(io.fixedHeight, roundUp(Math.min(height, tile + 2 * pad), mult));
        int[] region = new int[maxInW * maxInH];
        FloatBuffer inputBuffer = ByteBuffer.allocateDirect(3 * maxInW * maxInH * Float.BYTES)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        int[] outRow = new int[tile * scale * tile * scale];

        String inputName = io.inputName;
        try {
            for (int y = 0; y < height; y += tile) {
                for (int x = 0; x < width; x += tile) {
                    int coreW = Math.min(tile, width - x);
                    int coreH = Math.min(tile, height - y);
                    int x0 = Math.max(0, x - pad);
                    int y0 = Math.max(0, y - pad);
                    int x1 = Math.min(width, x + coreW + pad);
                    int y1 = Math.min(height, y + coreH + pad);
                    int regW = x1 - x0;
                    int regH = y1 - y0;
                    int inW = io.fixedWidth > 0 ? io.fixedWidth : roundUp(regW, mult);
                    int inH = io.fixedHeight > 0 ? io.fixedHeight : roundUp(regH, mult);

                    src.getRGB(x0, y0, regW, regH, region, 0, regW);
                    fillInput(inputBuffer, region, regW, regH, inW, inH, range, io.nchw);

                    long[] shape = io.nchw ? new long[]{1, 3, inH, inW} : new long[]{1, inH, inW, 3};
                    try (OnnxTensor in = OnnxTensor.createTensor(env, inputBuffer, shape);
                         OrtSession.Result res = session.run(Collections.singletonMap(inputName, in))) {
                        if (!(res.get(0) instanceof OnnxTensor out)) {
                            throw new PermanentProcessingException("Model did not return a tensor");
                        }
                        long[] os = out.getInfo().getShape();
                        int outH = (int) (io.nchw ? os[2] : os[1]);
                        int outW = (int) (io.nchw ? os[3] : os[2]);
                        if (outW != inW * scale || outH != inH * scale) {
                            throw new PermanentProcessingException("Model output " + outW + "x" + outH
                                    + " does not match expected scale x" + scale + " for input " + inW + "x" + inH);
                        }
                        writeCore(out.getFloatBuffer(), outW, outH, io.nchw, range,
                                (x - x0) * scale, (y - y0) * scale, coreW * scale, coreH * scale, outRow);
                        result.setRGB(x * scale, y * scale, coreW * scale, coreH * scale, outRow, 0, coreW * scale);
                    }
                }
            }
        } catch (OrtException e) {
            throw new PermanentProcessingException("Inference failed: " + e.getMessage());
        }
        if (hasAlpha) {
            applyAlpha(src, result, scale);
        }
        return result;
    }

    private static int roundUp(int v, int multiple) {
        return multiple <= 1 ? v : ((v + multiple - 1) / multiple) * multiple;
    }

    /**
     * The ONNX models only see RGB. Alpha is upscaled separately with bicubic interpolation
     * and recombined into the ARGB result (T-013).
     */
    private static void applyAlpha(BufferedImage src, BufferedImage result, int scale) {
        int w = src.getWidth();
        int h = src.getHeight();
        BufferedImage alpha = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            src.getRGB(0, y, w, 1, row, 0, w);
            for (int x = 0; x < w; x++) {
                int a = row[x] >>> 24;
                row[x] = (a << 16) | (a << 8) | a;
            }
            alpha.setRGB(0, y, w, 1, row, 0, w);
        }
        BufferedImage big = new BicubicUpscaleEngine().upscale(alpha, scale);
        int ow = result.getWidth();
        int[] a = new int[ow];
        int[] px = new int[ow];
        for (int y = 0; y < result.getHeight(); y++) {
            big.getRGB(0, y, ow, 1, a, 0, ow);
            result.getRGB(0, y, ow, 1, px, 0, ow);
            for (int x = 0; x < ow; x++) {
                px[x] = ((a[x] & 0xFF) << 24) | (px[x] & 0x00FFFFFF);
            }
            result.setRGB(0, y, ow, 1, px, 0, ow);
        }
    }

    /** Fills the (reused) input buffer; pixels beyond the region (fixed-size models) replicate the edge. */
    private static void fillInput(FloatBuffer buf, int[] region, int regW, int regH,
                                  int inW, int inH, float range, boolean nchw) {
        float k = range / 255.0f;
        buf.clear();
        int plane = inW * inH;
        for (int j = 0; j < inH; j++) {
            int sy = Math.min(j, regH - 1);
            for (int i = 0; i < inW; i++) {
                int p = region[sy * regW + Math.min(i, regW - 1)];
                float r = ((p >> 16) & 0xFF) * k;
                float g = ((p >> 8) & 0xFF) * k;
                float b = (p & 0xFF) * k;
                int idx = j * inW + i;
                if (nchw) {
                    buf.put(idx, r);
                    buf.put(plane + idx, g);
                    buf.put(2 * plane + idx, b);
                } else {
                    buf.put(3 * idx, r);
                    buf.put(3 * idx + 1, g);
                    buf.put(3 * idx + 2, b);
                }
            }
        }
        buf.limit(3 * plane).position(0);
    }

    /** Converts the core window (padding cropped away) of the model output to opaque ARGB ints. */
    private static void writeCore(FloatBuffer fb, int outW, int outH, boolean nchw, float range,
                                  int offX, int offY, int coreW, int coreH, int[] dst) {
        float k = 255.0f / range;
        int plane = outW * outH;
        for (int j = 0; j < coreH; j++) {
            for (int i = 0; i < coreW; i++) {
                int idx = (offY + j) * outW + offX + i;
                float r, g, b;
                if (nchw) {
                    r = fb.get(idx);
                    g = fb.get(plane + idx);
                    b = fb.get(2 * plane + idx);
                } else {
                    r = fb.get(3 * idx);
                    g = fb.get(3 * idx + 1);
                    b = fb.get(3 * idx + 2);
                }
                dst[j * coreW + i] = 0xFF000000 | (to8bit(r * k) << 16) | (to8bit(g * k) << 8) | to8bit(b * k);
            }
        }
    }

    private static int to8bit(float v) {
        int i = (int) (v + 0.5f);
        return i < 0 ? 0 : Math.min(i, 255);
    }

    /** Input description read from the model session (name, layout, fixed spatial dims). */
    private record ModelIo(String inputName, boolean nchw, int fixedHeight, int fixedWidth) {
    }

    private ModelIo describe(OrtSession session) {
        try {
            String name = session.getInputNames().iterator().next();
            NodeInfo node = session.getInputInfo().get(name);
            if (!(node.getInfo() instanceof TensorInfo ti) || ti.getShape().length != 4) {
                throw new PermanentProcessingException("Model input must be a 4D tensor");
            }
            if (ti.type != OnnxJavaType.FLOAT) {
                throw new PermanentProcessingException("Unsupported model input type: " + ti.type);
            }
            long[] s = ti.getShape();
            boolean nchw = s[1] == 3 || s[3] != 3;
            int h = (int) (nchw ? s[2] : s[1]);
            int w = (int) (nchw ? s[3] : s[2]);
            return new ModelIo(name, nchw, Math.max(h, 0), Math.max(w, 0));
        } catch (OrtException e) {
            throw new PermanentProcessingException("Cannot read model input info: " + e.getMessage());
        }
    }

    @Override
    public void close() {
        if (session != null) {
            try {
                session.close();
            } catch (OrtException ignored) {
            }
            session = null;
        }
    }
}