package com.upscaller.inference_worker.service;

import com.upscaller.inference_worker.config.WorkerProperties;
import com.upscaller.inference_worker.dto.QualityReport;
import com.upscaller.inference_worker.dto.TaskMessage;
import com.upscaller.inference_worker.error.PermanentProcessingException;
import com.upscaller.inference_worker.imaging.ImageDecoder;
import com.upscaller.inference_worker.imaging.ImageEncoder;
import com.upscaller.inference_worker.imaging.OutputFormat;
import com.upscaller.inference_worker.inference.BicubicUpscaleEngine;
import com.upscaller.inference_worker.inference.EngineSelector;
import com.upscaller.inference_worker.inference.QualityMetrics;
import com.upscaller.inference_worker.model.Profile;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.awt.image.BufferedImage;
import java.time.Duration;

@Slf4j
@Service
public class UpscaleService {

    private final StorageService storage;
    private final EngineSelector selector;
    private final WorkerProperties props;
    private final MeterRegistry meterRegistry;

    @Autowired
    public UpscaleService(StorageService storage, EngineSelector selector, WorkerProperties props,
                          @Autowired(required = false) MeterRegistry meterRegistry) {
        this.storage = storage;
        this.selector = selector;
        this.props = props;
        this.meterRegistry = meterRegistry;
    }

    public UpscaleService(StorageService storage, EngineSelector selector, WorkerProperties props) {
        this(storage, selector, props, null);
    }

    public record Result(String resultKey, String modelId, long processingMs, QualityReport quality, long sizeBytes) {
    }

    /** Processes one task: selects the engine by model/profile, upscales, stores the PNG. */
    public Result process(TaskMessage task) {
        long started = System.nanoTime();
        int scale = task.getScaleFactor() == null ? 0 : task.getScaleFactor();
        if (scale != 2 && scale != 4) {
            throw new PermanentProcessingException("Unsupported scale factor: " + scale);
        }

        EngineSelector.Selection sel = selector.select(task.getModelId(), Profile.parse(task.getProfile()), scale);
        if (sel.downgraded()) {
            log.warn("Task {} downgraded to {} (requested model={}, profile={})", task.getTaskId(),
                    sel.registered().info().id(), task.getModelId(), task.getProfile());
        }

        OutputFormat format;
        try {
            format = OutputFormat.parse(task.getOutputFormat());
        } catch (IllegalArgumentException e) {
            throw new PermanentProcessingException(e.getMessage());
        }

        long decodeStart = System.nanoTime();
        byte[] original = storage.download(task.getOriginalFileKey());
        BufferedImage input = ImageDecoder.decode(original, scale,
                new ImageDecoder.Limits(props.getMaxInputPixels(), props.getMaxOutputPixels()));

        BufferedImage reference = null;
        if (Boolean.TRUE.equals(task.getGroundTruth()) && task.getReferenceFileKey() != null) {
            try {
                byte[] refBytes = storage.download(task.getReferenceFileKey());
                reference = ImageDecoder.decode(refBytes, 1,
                        new ImageDecoder.Limits(props.getMaxInputPixels() * 4, props.getMaxOutputPixels()));
            } catch (Exception ex) {
                log.warn("Could not download/decode reference image {}: {}", task.getReferenceFileKey(), ex.getMessage());
            }
        }
        long decodeDuration = System.nanoTime() - decodeStart;

        long inferStart = System.nanoTime();
        BufferedImage output = sel.registered().engine().upscale(input, scale);
        long inferDuration = System.nanoTime() - inferStart;

        QualityReport quality = computeQuality(input, output, scale, sel.registered().info().isBicubic(), reference);

        long encodeStart = System.nanoTime();
        byte[] encoded = ImageEncoder.encode(output, format, props.getJpegQuality());
        long encodeDuration = System.nanoTime() - encodeStart;

        // Deterministic key: re-processing the same task overwrites the same object.
        String resultKey = "results/" + task.getTaskId() + "." + format.extension;
        storage.upload(resultKey, encoded, format.contentType);

        long totalMs = (System.nanoTime() - started) / 1_000_000L;

        if (meterRegistry != null) {
            String poolTag = props.getPool() == null || props.getPool().isEmpty() ? "all" : props.getPool().get(0);
            Timer.builder("upscale.inference.seconds")
                    .tags("model", sel.registered().info().id(), "pool", poolTag)
                    .publishPercentileHistogram()
                    .register(meterRegistry)
                    .record(Duration.ofNanos(inferDuration));
            Timer.builder("upscale.decode.encode.seconds")
                    .tags("format", format.name().toLowerCase())
                    .register(meterRegistry)
                    .record(Duration.ofNanos(decodeDuration + encodeDuration));
            Counter.builder("upscale.tasks.total")
                    .tags("model", sel.registered().info().id(), "status", "COMPLETED")
                    .register(meterRegistry)
                    .increment();
        }

        return new Result(resultKey, sel.registered().info().id(), totalMs, quality, encoded.length);
    }

    private QualityReport computeQuality(BufferedImage input, BufferedImage output, int scale,
                                         boolean isBicubic, BufferedImage reference) {
        WorkerProperties.QualityMetrics cfg = props.getQualityMetrics();
        if (!cfg.isEnabled() || (long) output.getWidth() * output.getHeight() > cfg.getMaxOutputPixels()) {
            return null;
        }
        try {
            BufferedImage baseline = isBicubic ? output : new BicubicUpscaleEngine().upscale(input, scale);
            return QualityMetrics.compute(input, output, scale, baseline, reference);
        } catch (RuntimeException | OutOfMemoryError e) {
            log.warn("Quality metrics failed: {}", e.toString());
            return null;
        }
    }
}
