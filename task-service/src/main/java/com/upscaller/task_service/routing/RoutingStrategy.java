package com.upscaller.task_service.routing;

import com.upscaller.task_service.analysis.ImageFeatures;

public interface RoutingStrategy {

    /** Name used in {@code routing.strategy}, metrics and per-request overrides. */
    String name();

    /**
     * @param features  may be {@code null} when the image could not be analysed
     * @param requested explicit user profile or {@code null} for automatic routing
     */
    RoutingDecision route(ImageFeatures features, int scale, SystemState state, Profile requested);

    default RoutingDecision route(ImageFeatures features, int scale, SystemState state) {
        return route(features, scale, state, null);
    }
}
