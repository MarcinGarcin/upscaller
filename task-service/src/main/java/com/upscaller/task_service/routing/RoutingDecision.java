package com.upscaller.task_service.routing;

/** Result of routing: which pool/queue and which model, why, and the expected processing cost. */
public record RoutingDecision(String pool, String modelId, Profile profile, String reason,
                              long estimatedCostMs, String strategy) {

    public RoutingDecision withReason(String newReason) {
        return new RoutingDecision(pool, modelId, profile, newReason, estimatedCostMs, strategy);
    }
}
