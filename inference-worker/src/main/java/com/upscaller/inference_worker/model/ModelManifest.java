package com.upscaller.inference_worker.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ModelManifest(int version, List<ModelInfo> models) {
}
