package com.upscaller.inference_worker.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

@Data
@ConfigurationProperties(prefix = "worker")
public class WorkerProperties {
    private String modelsDir = "/models";
    /** Manifest file name inside {@link #modelsDir}. */
    private String manifestFile = "manifest.json";
    private int intraOpThreads = 2;
    private int interOpThreads = 1;
    private long maxInputPixels = 25_000_000L;
    private long maxOutputPixels = 100_000_000L;
    /** Legacy file names, used only when no manifest exists. */
    private String modelX2 = "compact-x2.onnx";
    private String modelX4 = "compact-x4.onnx";

    private float valueRange = 1.0f;
    private int tileSize = 256;
    private int tilePadding = 16;
    /** JPEG output quality (0..1) when a task asks for outputFormat=jpeg. */
    private float jpegQuality = 0.92f;

    /** Pools this worker consumes: any of fast, standard, heavy; or "all". */
    private List<String> pool = new ArrayList<>(List.of("all"));
    /** Model ids or families this worker loads (empty = every model in the manifest). */
    private List<String> models = new ArrayList<>();
    /** When the requested model/profile is unavailable: downgrade to a cheaper engine instead of failing. */
    private boolean fallbackDowngrade = false;

    private QualityMetrics qualityMetrics = new QualityMetrics();

    @Data
    public static class QualityMetrics {
        private boolean enabled = false;
        /** Metrics are skipped for outputs larger than this. */
        private long maxOutputPixels = 16_000_000L;
    }
}
