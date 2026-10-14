package com.upscaller.inference_worker.inference;

import java.awt.image.BufferedImage;

public interface UpscaleEngine {
    /** @param src TYPE_INT_RGB image; @return image scaled by scaleFactor */
    BufferedImage upscale(BufferedImage src, int scaleFactor);
}
