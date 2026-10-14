package com.upscaller.task_service.routing;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.Locale;
import java.util.Set;

/** Subset of a {@code models/manifest.json} entry that the router and the models API need. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ModelInfo(String id, int scale, String family, String contentType, String precision,
                        Double expectedCost, Double costA, Double costB, Boolean supportsAlpha,
                        String name, String type, String description, String license, String paper,
                        String trainedOn, String source, String sourceUrl, String conversion) {

    /** Families implemented as classical resampling in the worker (same list as the worker's ModelInfo). */
    static final Set<String> CLASSICAL_FAMILIES = Set.of("nearest", "bilinear", "bicubic", "lanczos");

    /** Entries without the descriptive fields (older manifests, tests). */
    public ModelInfo(String id, int scale, String family, String contentType, String precision,
                     Double expectedCost, Double costA, Double costB, Boolean supportsAlpha) {
        this(id, scale, family, contentType, precision, expectedCost, costA, costB, supportsAlpha,
                null, null, null, null, null, null, null, null, null);
    }

    public boolean alphaCapable() {
        return supportsAlpha == null || supportsAlpha;
    }

    /** "classical" or "neural"; inferred from the family when the manifest does not say. */
    public String kind() {
        if (type != null && !type.isBlank()) {
            return type.toLowerCase(Locale.ROOT);
        }
        return family != null && CLASSICAL_FAMILIES.contains(family.toLowerCase(Locale.ROOT)) ? "classical" : "neural";
    }

    public boolean isClassical() {
        return "classical".equals(kind());
    }

    /** Display name: manifest name or the id. */
    public String displayName() {
        return name != null && !name.isBlank() ? name : id;
    }

    /**
     * Estimated processing time for an image of {@code megapixels} input size:
     * fitted latency model {@code ms = a*MP + b} (T-106) if present, else {@code expectedCost * MP}.
     */
    public double estimateMs(double megapixels, double fallbackMsPerMp) {
        if (costA != null) {
            return Math.max(1.0, costA * megapixels + (costB == null ? 0 : costB));
        }
        double perMp = expectedCost != null ? expectedCost : fallbackMsPerMp;
        return Math.max(1.0, perMp * megapixels);
    }
}
