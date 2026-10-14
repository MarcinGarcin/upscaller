package com.upscaller.inference_worker.service;

import com.upscaller.inference_worker.config.WorkerProperties;
import com.upscaller.inference_worker.dto.TaskMessage;
import com.upscaller.inference_worker.error.PermanentProcessingException;
import com.upscaller.inference_worker.dto.QualityReport;
import com.upscaller.inference_worker.imaging.ImageDecoder;
import com.upscaller.inference_worker.imaging.ImageEncoder;
import com.upscaller.inference_worker.imaging.OutputFormat;
import com.upscaller.inference_worker.inference.BicubicUpscaleEngine;
import com.upscaller.inference_worker.inference.EngineSelector;
import com.upscaller.inference_worker.inference.QualityMetrics;
import com.upscaller.inference_worker.model.Profile;
import lombok.extern.slf4j.Slf4j;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.awt.image.BufferedImage;

@Slf4j
@Service
@RequiredArgsConstructor
public class UpscaleService {

    private final StorageService storage;
    private final EngineSelector selector;
    private final WorkerProperties props;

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

        byte[] original = storage.download(task.getOriginalFileKey());
        BufferedImage input = ImageDecoder.decode(original, scale,
                new ImageDecoder.Limits(props.getMaxInputPixels(), props.getMaxOutputPixels()));
        BufferedImage output = sel.registered().engine().upscale(input, scale);
        QualityReport quality = computeQuality(input, output, scale, sel.registered().info().isBicubic());
        byte[] encoded = ImageEncoder.encode(output, format, props.getJpegQuality());

        // Deterministic key: re-processing the same task overwrites the same object.
        String resultKey = "results/" + task.getTaskId() + "." + format.extension;
        storage.upload(resultKey, encoded, format.contentType);
        return new Result(resultKey, sel.registered().info().id(),
                (System.nanoTime() - started) / 1_000_000L, quality, encoded.length);
    }

    private QualityReport computeQuality(BufferedImage input, BufferedImage output, int scale, boolean isBicubic) {
        WorkerProperties.QualityMetrics cfg = props.getQualityMetrics();
        if (!cfg.isEnabled() || (long) output.getWidth() * output.getHeight() > cfg.getMaxOutputPixels()) {
            return null;
        }
        try {
            BufferedImage baseline = isBicubic ? output : new BicubicUpscaleEngine().upscale(input, scale);
            return QualityMetrics.compute(input, output, scale, baseline);
        } catch (RuntimeException | OutOfMemoryError e) {
            log.warn("Quality metrics failed: {}", e.toString());
            return null;
        }
    }
}
