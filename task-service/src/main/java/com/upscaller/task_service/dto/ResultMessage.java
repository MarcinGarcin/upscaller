package com.upscaller.task_service.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Data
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
    private QualityReport quality;
    private Long resultSizeBytes;

    public ResultMessage(UUID taskId, String status, String resultFileKey, String errorMessage) {
        this.taskId = taskId;
        this.status = status;
        this.resultFileKey = resultFileKey;
        this.errorMessage = errorMessage;
    }
}
