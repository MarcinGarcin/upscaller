package com.upscaller.task_service.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;
import java.util.UUID;

/** Contract with inference-worker; see contracts/task-message.json (checked by contract tests on both sides). */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class TaskMessage {
    private UUID taskId;
    private Integer scaleFactor;
    private String originalFileKey;
    private String referenceFileKey;
    private Boolean groundTruth;
    private String modelId;
    private String profile;
    private String routingReason;
    private Map<String, Object> features;
    /** png (default) | jpeg */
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
