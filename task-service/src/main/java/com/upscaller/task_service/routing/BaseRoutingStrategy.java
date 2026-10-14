package com.upscaller.task_service.routing;

import com.upscaller.task_service.analysis.ImageFeatures;

/** Common helpers: explicit-profile requests and decision construction. */
abstract class BaseRoutingStrategy implements RoutingStrategy {

    protected final ModelCatalog catalog;

    BaseRoutingStrategy(ModelCatalog catalog) {
        this.catalog = catalog;
    }

    @Override
    public final RoutingDecision route(ImageFeatures f, int scale, SystemState state, Profile requested) {
        if (requested != null) {
            ModelInfo m = catalog.forProfile(requested, scale)
                    .orElseThrow(() -> new IllegalStateException("No model for profile " + requested + " x" + scale));
            return decision(m, f, "user requested profile " + requested);
        }
        return decide(f, scale, state);
    }

    protected abstract RoutingDecision decide(ImageFeatures f, int scale, SystemState state);

    protected RoutingDecision decision(ModelInfo m, ImageFeatures f, String reason) {
        long cost = Math.round(catalog.costMs(m, f == null ? null : f.megapixels()));
        return new RoutingDecision(catalog.poolOf(m), m.id(), ModelCatalog.profileOf(m), reason, cost, name());
    }

    protected ModelInfo require(String family, int scale) {
        return catalog.find(family, scale)
                .orElseThrow(() -> new IllegalStateException("No '" + family + "' model for x" + scale));
    }
}
