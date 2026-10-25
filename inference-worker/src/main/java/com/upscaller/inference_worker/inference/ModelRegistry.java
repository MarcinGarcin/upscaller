package com.upscaller.inference_worker.inference;

import ai.onnxruntime.OrtEnvironment;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.upscaller.inference_worker.config.WorkerProperties;
import com.upscaller.inference_worker.model.ModelInfo;
import com.upscaller.inference_worker.model.ModelManifest;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Loads every model of {@code models/manifest.json} that matches this worker's {@code worker.models}
 * selection (T-100). Without a manifest it falls back to the legacy {@code modelX2/modelX4} file names.
 * Classical resampling families (nearest, bilinear, bicubic, lanczos) are real engines implemented in Java.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ModelRegistry {

    public record Registered(ModelInfo info, UpscaleEngine engine) {
    }

    private final OrtEnvironment env;
    private final WorkerProperties props;
    private final ObjectMapper objectMapper;
    private final Map<String, Registered> engines = new LinkedHashMap<>();
    private volatile boolean healthy = false;

    @PostConstruct
    public void init() {
        List<String> effective = props.effectiveModels();
        for (ModelInfo info : readManifest()) {
            if (!info.matches(effective)) {
                log.info("Model {} not selected for this worker (effectiveModels={})", info.id(), effective);
                continue;
            }
            if (info.isClassical()) {
                try {
                    engines.put(info.id(), new Registered(info, new ClassicalUpscaleEngine(
                            ClassicalUpscaleEngine.Method.fromFamily(info.family()))));
                } catch (IllegalArgumentException e) {
                    log.warn("Model {} is declared classical but family '{}' is unknown, skipping", info.id(), info.family());
                }
                continue;
            }
            if (info.file() == null) {
                continue;
            }
            OnnxUpscaleEngine engine = new OnnxUpscaleEngine(env, props, info);
            engine.init();
            if (engine.isLoaded()) {
                engines.put(info.id(), new Registered(info, engine));
            } else {
                log.warn("Model file {} for {} not found in {}, skipping", info.file(), info.id(), props.getModelsDir());
            }
        }
        log.info("Loaded {} engines: {}", engines.size(), engines.keySet());
        healthy = !engines.isEmpty();
        if (!healthy) {
            log.warn("No engines loaded for worker with pool={}", props.getPool());
        }
    }

    public boolean isHealthy() {
        return healthy;
    }

    List<ModelInfo> readManifest() {
        Path manifest = Paths.get(props.getModelsDir(), props.getManifestFile());
        if (Files.exists(manifest)) {
            try {
                ModelManifest m = objectMapper.readValue(manifest.toFile(), ModelManifest.class);
                if (m.models() != null) {
                    return m.models();
                }
            } catch (IOException e) {
                throw new IllegalStateException("Cannot read model manifest " + manifest, e);
            }
        }
        log.warn("No manifest at {}, using legacy model file names", manifest);
        List<ModelInfo> legacy = new ArrayList<>();
        legacy.add(legacy(2, props.getModelX2()));
        legacy.add(legacy(4, props.getModelX4()));
        for (int s : new int[]{2, 4}) {
            legacy.add(new ModelInfo("bicubic-x" + s, null, s, ModelInfo.BICUBIC, 1f, 0, null,
                    "fp32", "cpu", "any", null, null, null, true));
        }
        return legacy;
    }

    private ModelInfo legacy(int scale, String file) {
        String id = file.endsWith(".onnx") ? file.substring(0, file.length() - 5) : file;
        return new ModelInfo(id, file, scale, "compact", props.getValueRange(), props.getTileSize(), null,
                "fp32", "cpu", "any", null, null, null, true);
    }

    public Optional<Registered> get(String id) {
        return Optional.ofNullable(id == null ? null : engines.get(id));
    }

    public Collection<Registered> all() {
        return engines.values();
    }

    public Optional<Registered> findByFamily(String family, int scale) {
        return engines.values().stream()
                .filter(r -> r.info().family().equalsIgnoreCase(family) && r.info().scale() == scale)
                .findFirst();
    }

    @PreDestroy
    public void close() {
        for (Registered r : engines.values()) {
            if (r.engine() instanceof AutoCloseable c) {
                try {
                    c.close();
                } catch (Exception ignored) {
                }
            }
        }
        engines.clear();
    }
}
