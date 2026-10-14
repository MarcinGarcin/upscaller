package com.upscaller.task_service.analysis;

/**
 * Cheap, deterministic image descriptors used by the router (T-102). Formulas: docs/image-features.md.
 *
 * @param width            original width in pixels
 * @param height           original height in pixels
 * @param megapixels       width*height / 1e6
 * @param aspectRatio      width / height
 * @param fileSizeBytes    size of the uploaded file
 * @param bytesPerPixel    fileSizeBytes / (width*height): proxy for compression level
 * @param format           png | jpeg | webp | ...
 * @param hasAlpha         image has an alpha channel
 * @param edgeDensity      fraction of pixels whose Sobel magnitude exceeds {@link ImageAnalyzer#EDGE_THRESHOLD}
 * @param laplacianVariance variance of the 4-neighbour Laplacian (sharpness; low = blurry)
 * @param entropy          Shannon entropy of the luma histogram, bits (0..8)
 * @param highFreqEnergy   share of luma energy removed by a 3x3 box blur (0..1)
 * @param uniqueColors     distinct colours after 5-bit/channel quantisation (palette size)
 * @param flatRegionRatio  fraction of 8x8 blocks with luma variance &lt;= {@link ImageAnalyzer#FLAT_VARIANCE}
 * @param noiseEstimate    Immerkaer noise sigma (luma levels) measured at native resolution
 * @param jpegBlockiness   8x8 block-boundary discontinuity vs. interior, capped at 10 (0 = none)
 */
public record ImageFeatures(
        int width,
        int height,
        double megapixels,
        double aspectRatio,
        long fileSizeBytes,
        double bytesPerPixel,
        String format,
        boolean hasAlpha,
        double edgeDensity,
        double laplacianVariance,
        double entropy,
        double highFreqEnergy,
        int uniqueColors,
        double flatRegionRatio,
        double noiseEstimate,
        double jpegBlockiness) {
}
