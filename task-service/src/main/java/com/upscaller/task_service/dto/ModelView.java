package com.upscaller.task_service.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.upscaller.task_service.routing.ModelCatalog;
import com.upscaller.task_service.routing.ModelInfo;

/** A model/method the user can choose for an upscaling task (GET /api/v1/models). */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ModelView(String id, String name, String family, String type, int scale, String description,
                        String pool, String profile, String precision, String contentType, boolean supportsAlpha,
                        /** Indicative processing cost in ms per input megapixel (calibrated if available). */
                        long costMsPerMp,
                        String license, String paper, String trainedOn, String source, String sourceUrl,
                        String conversion) {

    public static ModelView of(ModelInfo m, ModelCatalog catalog) {
        return new ModelView(m.id(), m.displayName(), m.family(), m.kind(), m.scale(), m.description(),
                catalog.poolOf(m), ModelCatalog.profileOf(m).name(), m.precision(), m.contentType(), m.alphaCapable(),
                Math.round(catalog.costMs(m, 1.0)),
                m.license(), m.paper(), m.trainedOn(), m.source(), m.sourceUrl(), m.conversion());
    }
}
