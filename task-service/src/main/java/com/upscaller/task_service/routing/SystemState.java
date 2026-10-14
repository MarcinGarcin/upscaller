package com.upscaller.task_service.routing;

import java.util.Map;

/** Snapshot of the system as seen by the router (T-105). Empty = no information. */
public record SystemState(Map<String, PoolState> pools) {

    public static SystemState empty() {
        return new SystemState(Map.of());
    }

    public PoolState pool(String name) {
        return pools.get(name);
    }
}
