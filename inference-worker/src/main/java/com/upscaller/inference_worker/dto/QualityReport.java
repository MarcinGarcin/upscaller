package com.upscaller.inference_worker.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** System-computed quality metrics (T-109). All values are on the luma channel. */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class QualityReport {
    /** PSNR (dB) of the result vs. bicubic upscaling of the input (capped at 100). */
    private Double psnrVsBicubic;
    /** SSIM of the result vs. bicubic upscaling of the input. */
    private Double ssimVsBicubic;
    /** PSNR (dB) of the result box-downscaled to the input size vs. the input. */
    private Double psnrRoundTrip;
    /** SSIM of the result box-downscaled to the input size vs. the input. */
    private Double ssimRoundTrip;
}
