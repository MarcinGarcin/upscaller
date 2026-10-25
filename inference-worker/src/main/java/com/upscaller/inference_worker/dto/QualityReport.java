package com.upscaller.inference_worker.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** System-computed quality metrics reported by the worker (T-109, TH-06, TH-08). */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class QualityReport {
    private Double psnrVsBicubic;
    private Double ssimVsBicubic;
    private Double psnrRoundTrip;
    private Double ssimRoundTrip;
    private Double psnrVsReference;
    private Double ssimVsReference;
    private Double outputLaplacianVariance;
    private Double outputEdgeDensity;
    private Double outputNoiseEstimate;

    public QualityReport(Double psnrVsBicubic, Double ssimVsBicubic, Double psnrRoundTrip, Double ssimRoundTrip) {
        this(psnrVsBicubic, ssimVsBicubic, psnrRoundTrip, ssimRoundTrip, null, null, null, null, null);
    }
}
