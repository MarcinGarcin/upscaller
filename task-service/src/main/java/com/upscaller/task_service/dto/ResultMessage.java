package com.upscaller.task_service.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ResultMessage {
    private UUID taskId;
    private String status;
    private String resultFileKey;
    private String errorMessage;
    private String modelId;
    private Long processingMs;
    private String workerId;
    @JsonFormat(shape = JsonFormat.Shape.STRING)
    private Instant startedAt;
    @JsonFormat(shape = JsonFormat.Shape.STRING)
    private Instant completedAt;
    private QualityReport quality;
    private Long resultSizeBytes;

    public ResultMessage(UUID taskId, String status, String resultFileKey, String errorMessage) {
        this.taskId = taskId;
        this.status = status;
        this.resultFileKey = resultFileKey;
        this.errorMessage = errorMessage;
    }

    public ResultMessage(UUID taskId, String status, String resultFileKey, String errorMessage,
                         String modelId, Long processingMs, QualityReport quality, Long resultSizeBytes) {
        this(taskId, status, resultFileKey, errorMessage, modelId, processingMs, null, null, null, quality, resultSizeBytes);
    }
}
