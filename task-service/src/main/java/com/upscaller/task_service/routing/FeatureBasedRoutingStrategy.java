package com.upscaller.task_service.routing;

import com.upscaller.task_service.analysis.ImageFeatures;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Rule-based routing on image features; thresholds come from {@code routing.feature.*} (TH-05). Rules in order:
 * <ol>
 *   <li>unknown features -> default compact model</li>
 *   <li>tiny image, or very flat and edge-free -> bicubic on the fast pool</li>
 *   <li>illustration-like (flat, small palette) -> anime model</li>
 *   <li>large images -> compact (tiled) on the standard pool, never heavy</li>
 *   <li>compressed/blocky images (high JPEG blockiness) -> compact model trained on real-world artifacts</li>
 *   <li>detailed or noisy photos -> quality model on heavy pool (unless blurry via Laplacian variance)</li>
 *   <li>otherwise compact on the standard pool</li>
 * </ol>
 * Alpha-carrying images only go to engines that support alpha.
 */
@Component
public class FeatureBasedRoutingStrategy extends BaseRoutingStrategy {

    private final RoutingProperties.Feature cfg;

    public FeatureBasedRoutingStrategy(ModelCatalog catalog, RoutingProperties props) {
        super(catalog);
        this.cfg = props.getFeature();
    }

    @Override
    public String name() {
        return "feature-based";
    }

    @Override
    protected RoutingDecision decide(ImageFeatures f, int scale, SystemState state) {
        if (f == null) {
            return pick("compact", scale, null, "no image features available -> default compact");
        }
        if (f.megapixels() < cfg.getTinyMegapixels()) {
            return pick("bicubic", scale, f, String.format("tiny image (%.3f MP < %.3f)",
                    f.megapixels(), cfg.getTinyMegapixels()));
        }
        if (f.flatRegionRatio() >= cfg.getFlatFastRatio() && f.edgeDensity() < cfg.getFlatFastEdgeDensity()) {
            return pick("bicubic", scale, f, String.format("very flat image (flat=%.2f, edges=%.3f)",
                    f.flatRegionRatio(), f.edgeDensity()));
        }
        if (f.flatRegionRatio() >= cfg.getIllustrationFlatRatio() && f.uniqueColors() <= cfg.getIllustrationMaxColors()) {
            return pick("anime", scale, f, String.format("illustration-like (flat=%.2f, colors=%d)",
                    f.flatRegionRatio(), f.uniqueColors()));
        }
        if (f.megapixels() >= cfg.getLargeMegapixels()) {
            return pick("compact", scale, f, String.format("large image (%.1f MP >= %.1f): tiled standard",
                    f.megapixels(), cfg.getLargeMegapixels()));
        }
        if (f.jpegBlockiness() >= cfg.getBlockinessThreshold()) {
            return pick("compact", scale, f, String.format("compressed / blocky image (blockiness=%.2f >= %.2f): Real-ESRGAN compact",
                    f.jpegBlockiness(), cfg.getBlockinessThreshold()));
        }
        if (f.edgeDensity() >= cfg.getHeavyEdgeDensity() || f.noiseEstimate() >= cfg.getHeavyNoise()) {
            if (f.laplacianVariance() < cfg.getBlurryLaplacianVariance()) {
                return pick("compact", scale, f, String.format("blurry details (laplacian=%.1f < %.1f): avoiding quality",
                        f.laplacianVariance(), cfg.getBlurryLaplacianVariance()));
            }
            return pick("quality", scale, f, String.format("detailed photo (edges=%.3f, noise=%.1f)",
                    f.edgeDensity(), f.noiseEstimate()));
        }
        return pick("compact", scale, f, "default: general content");
    }

    private RoutingDecision pick(String family, int scale, ImageFeatures f, String reason) {
        Optional<ModelInfo> m = catalog.find(family, scale);
        if (m.isPresent() && f != null && f.hasAlpha() && !m.get().alphaCapable()) {
            m = Optional.empty();
            reason += "; " + family + " has no alpha support";
        }
        ModelInfo chosen = m.orElseGet(() -> catalog.all().stream()
                .filter(x -> x.scale() == scale && x.alphaCapable() && "compact".equalsIgnoreCase(x.family()))
                .findFirst().orElseGet(() -> require("compact", scale)));
        return decision(chosen, f, reason);
    }
}
