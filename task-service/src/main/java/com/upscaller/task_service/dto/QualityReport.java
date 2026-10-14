package com.upscaller.task_service.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** System-computed quality metrics reported by the worker (T-109). */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class QualityReport {
    private Double psnrVsBicubic;
    private Double ssimVsBicubic;
    private Double psnrRoundTrip;
    private Double ssimRoundTrip;
}
