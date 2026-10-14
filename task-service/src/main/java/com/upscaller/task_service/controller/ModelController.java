package com.upscaller.task_service.controller;

import com.upscaller.task_service.dto.ModelView;
import com.upscaller.task_service.routing.ModelCatalog;
import com.upscaller.task_service.routing.ModelInfo;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Comparator;
import java.util.List;

/**
 * The catalogue of selectable methods: classical resamplers first (cheapest first), then neural models by cost.
 * Pass {@code modelId} of an entry to {@code POST /api/v1/tasks} to use it explicitly.
 */
@RestController
@RequestMapping("/api/v1/models")
@RequiredArgsConstructor
public class ModelController {

    private final ModelCatalog catalog;

    @GetMapping
    public List<ModelView> list(@RequestParam(value = "scale", required = false) Integer scale,
                                @RequestParam(value = "type", required = false) String type) {
        return catalog.all().stream()
                .filter(m -> scale == null || m.scale() == scale)
                .filter(m -> type == null || type.isBlank() || m.kind().equalsIgnoreCase(type.trim()))
                .sorted(Comparator.comparing((ModelInfo m) -> m.isClassical() ? 0 : 1)
                        .thenComparingDouble(m -> catalog.costMs(m, 1.0))
                        .thenComparing(ModelInfo::id))
                .map(m -> ModelView.of(m, catalog))
                .toList();
    }
}
