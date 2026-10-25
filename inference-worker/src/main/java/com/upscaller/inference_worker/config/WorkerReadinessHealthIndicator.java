package com.upscaller.inference_worker.config;

import com.upscaller.inference_worker.inference.ModelRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;

/**
 * Health indicator for Kubernetes readiness probe (TH-01, TH-03).
 * Turns UP only when required models/engines have been loaded.
 */
@Component
@RequiredArgsConstructor
public class WorkerReadinessHealthIndicator implements HealthIndicator {

    private final ModelRegistry registry;
    private final WorkerProperties props;

    @Override
    public Health health() {
        if (!registry.isHealthy()) {
            return Health.down()
                    .withDetail("pool", props.getPool())
                    .withDetail("reason", "No models/engines loaded for this worker")
                    .build();
        }
        return Health.up()
                .withDetail("pool", props.getPool())
                .withDetail("engines", registry.all().size())
                .build();
    }
}
