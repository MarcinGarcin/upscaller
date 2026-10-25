package com.upscaller.inference_worker.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;
import java.util.UUID;

/** Contract with task-service; see contracts/task-message.json (checked by contract tests on both sides). */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class TaskMessage {
    private UUID taskId;
    private Integer scaleFactor;
    private String originalFileKey;
    /** Key to the ground-truth high-resolution reference image in storage (if in benchmark mode). */
    private String referenceFileKey;
    /** If true, worker computes reference PSNR/SSIM metrics against referenceFileKey. */
    private Boolean groundTruth;
    /** Optional explicit model; wins over {@link #profile}. */
    private String modelId;
    /** Optional FAST|BALANCED|QUALITY; defaults to BALANCED. */
    private String profile;
    private String routingReason;
    /** Optional image features computed by task-service (informational for the worker). */
    private Map<String, Object> features;
    /** Optional png (default) | jpeg. */
    private String outputFormat;

    public TaskMessage(UUID taskId, Integer scaleFactor, String originalFileKey, String modelId, String profile,
                       String routingReason, Map<String, Object> features) {
        this(taskId, scaleFactor, originalFileKey, null, null, modelId, profile, routingReason, features, null);
    }

    public TaskMessage(UUID taskId, Integer scaleFactor, String originalFileKey) {
        this.taskId = taskId;
        this.scaleFactor = scaleFactor;
        this.originalFileKey = originalFileKey;
    }
}
