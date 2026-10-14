package com.upscaller.inference_worker.dto;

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
    /** Model that actually processed the task (may differ from the requested one after a downgrade). */
    private String modelId;
    /** Wall-clock processing time in the worker. */
    private Long processingMs;
    private QualityReport quality;
    /** Size of the stored result PNG. */
    private Long resultSizeBytes;

    public ResultMessage(UUID taskId, String status, String resultFileKey, String errorMessage) {
        this.taskId = taskId;
        this.status = status;
        this.resultFileKey = resultFileKey;
        this.errorMessage = errorMessage;
    }
}
