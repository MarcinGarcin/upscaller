package com.upscaller.task_service.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.upscaller.task_service.analysis.ImageFeatures;
import com.upscaller.task_service.domain.TaskEntity;
import lombok.Data;

import java.time.Instant;
import java.util.UUID;

@Data
@JsonInclude(JsonInclude.Include.NON_NULL)
public class TaskResponse {
    private UUID id;
    private String status;
    private Integer scaleFactor;
    private String originalFilename;
    /** True when COMPLETED and the result can be downloaded. */
    private Boolean resultAvailable;
    private Instant createdAt;
    private Instant updatedAt;

    private ImageFeatures features;
    private String routedPool;
    private String modelId;
    private String routingStrategy;
    private String routingReason;
    private Long estimatedCostMs;
    /** Estimated time until completion (queue wait + processing); null when final or unknown. */
    private Long etaMs;

    private String processedModelId;
    private Long processingMs;
    private QualityReport quality;
    private Long resultSizeBytes;
    private String requestedProfile;
    private String workerId;
    private Instant startedAt;
    private Instant completedAt;
    private Boolean groundTruth;
    private String errorMessage;

    public TaskResponse(TaskEntity entity) {
        this(entity, null);
    }

    public TaskResponse(TaskEntity entity, Long etaMs) {
        this.id = entity.getId();
        this.status = entity.getStatus().name();
        this.scaleFactor = entity.getScaleFactor();
        this.originalFilename = entity.getOriginalFilename();
        this.resultAvailable = entity.getStatus() == com.upscaller.task_service.domain.TaskStatus.COMPLETED
                && entity.getResultFileKey() != null;
        this.createdAt = entity.getCreatedAt();
        this.updatedAt = entity.getUpdatedAt();
        this.features = entity.getFeatures();
        this.routedPool = entity.getRoutedPool();
        this.modelId = entity.getModelId();
        this.routingStrategy = entity.getRoutingStrategy();
        this.routingReason = entity.getRoutingReason();
        this.estimatedCostMs = entity.getEstimatedCostMs();
        this.etaMs = etaMs;
        this.processedModelId = entity.getProcessedModelId();
        this.processingMs = entity.getProcessingMs();
        this.quality = entity.getQuality();
        this.resultSizeBytes = entity.getResultSizeBytes();
        this.requestedProfile = entity.getRequestedProfile();
        this.workerId = entity.getWorkerId();
        this.startedAt = entity.getStartedAt();
        this.completedAt = entity.getCompletedAt();
        this.groundTruth = entity.getGroundTruth();
        this.errorMessage = entity.getErrorMessage();
    }
}
