package com.upscaller.task_service.routing;

import com.upscaller.task_service.analysis.ImageFeatures;

import java.util.Map;

final class RoutingTestSupport {

    private RoutingTestSupport() {
    }

    static ModelCatalog catalog(RoutingProperties props) {
        return new ModelCatalog(props, ModelCatalog.defaults());
    }

    /** Photo-like defaults (many colours, moderate detail); override via the builder-style helper. */
    static F photo() {
        return new F();
    }

    static final class F {
        int w = 1000, h = 800;
        boolean alpha = false;
        double edge = 0.03, noise = 1.0, flat = 0.05, lap = 200, entropy = 7.5, hf = 0.3, block = 0;
        int colors = 9000;

        F size(int w, int h) { this.w = w; this.h = h; return this; }
        F alpha() { this.alpha = true; return this; }
        F edge(double v) { this.edge = v; return this; }
        F noise(double v) { this.noise = v; return this; }
        F flat(double v) { this.flat = v; return this; }
        F colors(int v) { this.colors = v; return this; }

        ImageFeatures build() {
            double mp = w * (double) h / 1e6;
            return new ImageFeatures(w, h, mp, w / (double) h, 100_000, 100_000 / (w * (double) h), "png", alpha,
                    edge, lap, entropy, hf, colors, flat, noise, block);
        }
    }

    static SystemState state(PoolState... pools) {
        Map<String, PoolState> m = new java.util.LinkedHashMap<>();
        for (PoolState p : pools) m.put(p.pool(), p);
        return new SystemState(m);
    }
}
