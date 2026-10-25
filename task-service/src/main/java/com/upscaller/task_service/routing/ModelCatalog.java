package com.upscaller.task_service.routing;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** Models the router can choose from (read from the manifest shared with the workers, T-100). */
@Slf4j
@Component
public class ModelCatalog {

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Manifest(List<ModelInfo> models) {
    }

    private final RoutingProperties props;
    private final ObjectMapper mapper;
    private final java.util.Map<String, Double> measuredMsPerMp = new java.util.concurrent.ConcurrentHashMap<>();
    private volatile List<ModelInfo> models = List.of();

    @Autowired
    public ModelCatalog(RoutingProperties props, ObjectMapper mapper) {
        this.props = props;
        this.mapper = mapper;
    }

    /** For tests / programmatic use. */
    public ModelCatalog(RoutingProperties props, List<ModelInfo> models) {
        this.props = props;
        this.mapper = null;
        this.models = List.copyOf(models);
    }

    @PostConstruct
    void load() {
        if (mapper == null) {
            return; // built programmatically (tests): keep the given models
        }
        File f = new File(props.getManifestPath());
        if (f.isFile()) {
            try {
                models = mapper.readValue(f, Manifest.class).models();
                log.info("Loaded {} models from {}", models.size(), f);
                return;
            } catch (IOException e) {
                log.warn("Cannot read manifest {}: {}; using built-in catalogue", f, e.toString());
            }
        } else {
            log.warn("Manifest {} not found; using built-in catalogue", f);
        }
        models = defaults();
        checkRoutedFamilies();
    }

    void checkRoutedFamilies() {
        if (props != null && props.getPoolByFamily() != null) {
            for (String family : props.getPoolByFamily().keySet()) {
                boolean present = models.stream().anyMatch(m -> m.family().equalsIgnoreCase(family));
                if (!present) {
                    log.warn("Routed family '{}' is not present in the model manifest (path: {})", family, props.getManifestPath());
                }
            }
        }
    }

    static List<ModelInfo> defaults() {
        List<ModelInfo> l = new ArrayList<>();
        for (int s : new int[]{2, 4}) {
            l.add(new ModelInfo("nearest-x" + s, s, "nearest", "any", "fp32", 5.0, null, null, true));
            l.add(new ModelInfo("bilinear-x" + s, s, "bilinear", "any", "fp32", 20.0, null, null, true));
            l.add(new ModelInfo("bicubic-x" + s, s, "bicubic", "any", "fp32", null, null, null, true));
            l.add(new ModelInfo("lanczos-x" + s, s, "lanczos", "any", "fp32", 50.0, null, null, true));
            l.add(new ModelInfo("compact-x" + s, s, "compact", "any", "fp32", 5000.0, null, null, true));
            l.add(new ModelInfo("anime-x" + s, s, "anime", "illustration", "fp32", 3800.0, null, null, true));
            l.add(new ModelInfo("quality-x" + s, s, "quality", "photo", "fp32", s == 2 ? 15000.0 : 99000.0,
                    null, null, true));
        }
        return l;
    }

    private static boolean isFp32(ModelInfo m) {
        return m.precision() == null || "fp32".equalsIgnoreCase(m.precision());
    }

    public List<ModelInfo> all() {
        return models;
    }

    public Optional<ModelInfo> find(String family, int scale) {
        return models.stream()
                .filter(m -> m.family().equalsIgnoreCase(family) && m.scale() == scale && isFp32(m))
                .findFirst()
                .or(() -> models.stream().filter(m -> m.family().equalsIgnoreCase(family) && m.scale() == scale).findFirst());
    }

    public Optional<ModelInfo> byId(String id) {
        return models.stream().filter(m -> m.id().equals(id)).findFirst();
    }

    public String poolOf(ModelInfo m) {
        return props.getPoolByFamily().getOrDefault(m.family().toLowerCase(Locale.ROOT), "standard");
    }

    public static Profile profileOf(ModelInfo m) {
        if (m.isClassical()) {
            return Profile.FAST;
        }
        return switch (m.family().toLowerCase(Locale.ROOT)) {
            case "quality", "swin2sr" -> Profile.QUALITY;
            default -> Profile.BALANCED;
        };
    }

    /** Records a measured execution to adapt the model's cost estimate over time. */
    public void recordMeasured(String modelId, double megapixels, long processingMs) {
        if (modelId != null && megapixels > 0 && processingMs > 0) {
            double rate = processingMs / megapixels;
            measuredMsPerMp.merge(modelId, rate, (old, v) -> old * 0.75 + v * 0.25);
            log.info("Model {} measured rate updated: ~{} ms/MP (last run: {} ms for {} MP)",
                    modelId, Math.round(measuredMsPerMp.get(modelId)), processingMs, megapixels);
        }
    }

    public double costMs(ModelInfo m, Double megapixels) {
        double mp = megapixels == null ? 1.0 : megapixels;
        Double measured = measuredMsPerMp.get(m.id());
        if (measured != null && measured > 0) {
            double b = m.costB() != null ? m.costB() : 0.0;
            return Math.max(1.0, measured * mp + b);
        }
        return m.estimateMs(mp, props.getBicubicCostMsPerMp());
    }

    /** Default family per explicit profile. */
    public String familyFor(Profile p) {
        return switch (p) {
            case FAST -> "bicubic";
            case BALANCED -> "compact";
            case QUALITY -> "quality";
        };
    }

    public Optional<ModelInfo> forProfile(Profile p, int scale) {
        return find(familyFor(p), scale);
    }

    /**
     * Models of the same scale that are cheaper than {@code than} for the given size, most expensive first.
     * Only models the router may pick on its own are candidates: neural models and the bicubic baseline.
     * The other classical resamplers (nearest, bilinear, lanczos) are explicit user choices.
     */
    public List<ModelInfo> cheaperThan(ModelInfo than, int scale, double megapixels, boolean needsAlpha) {
        double limit = costMs(than, megapixels);
        return models.stream()
                .filter(m -> m.scale() == scale && isFp32(m))
                .filter(m -> !m.isClassical() || "bicubic".equalsIgnoreCase(m.family()))
                .filter(m -> !needsAlpha || m.alphaCapable())
                .filter(m -> costMs(m, megapixels) < limit)
                .sorted(Comparator.comparingDouble((ModelInfo m) -> costMs(m, megapixels)).reversed())
                .toList();
    }
}
