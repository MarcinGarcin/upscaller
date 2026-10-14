package com.upscaller.inference_worker.inference;

/** Bicubic baseline (Keys kernel, a = -0.5): a real routable engine ("bicubic" family, FAST profile). */
public class BicubicUpscaleEngine extends ClassicalUpscaleEngine {

    public BicubicUpscaleEngine() {
        super(Method.BICUBIC);
    }
}
