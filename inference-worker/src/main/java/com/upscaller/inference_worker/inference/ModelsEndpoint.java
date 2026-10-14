package com.upscaller.inference_worker.inference;

import com.upscaller.inference_worker.config.WorkerProperties;
import com.upscaller.inference_worker.model.ModelInfo;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/** {@code GET /actuator/models}: models loaded by this worker and the pools it serves. */
@Component
@Endpoint(id = "models")
@RequiredArgsConstructor
public class ModelsEndpoint {

    private final ModelRegistry registry;
    private final WorkerProperties props;

    @ReadOperation
    public Map<String, Object> models() {
        List<ModelInfo> loaded = registry.all().stream().map(ModelRegistry.Registered::info).toList();
        return Map.of("pools", props.getPool(), "count", loaded.size(), "models", loaded);
    }
}
