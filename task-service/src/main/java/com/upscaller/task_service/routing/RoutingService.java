package com.upscaller.task_service.routing;

import com.upscaller.task_service.analysis.ImageFeatures;
import com.upscaller.task_service.error.ApiException;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Slf4j
@Service
public class RoutingService {

    private final Map<String, RoutingStrategy> strategies;
    private final RoutingProperties props;
    private final SystemStateService stateService;
    private final MeterRegistry meters;
    private final ModelCatalog catalog;

    public RoutingService(List<RoutingStrategy> strategies, RoutingProperties props,
                          SystemStateService stateService, MeterRegistry meters, ModelCatalog catalog) {
        this.props = props;
        this.catalog = catalog;
        this.stateService = stateService;
        this.meters = meters;

        Map<String, RoutingStrategy> map = new HashMap<>();
        for (RoutingStrategy s : strategies) {
            RoutingStrategy existing = map.put(s.name(), s);
            if (existing != null) {
                throw new IllegalStateException("Duplicate routing strategy name: " + s.name());
            }
        }
        this.strategies = Collections.unmodifiableMap(map);

        if (!this.strategies.containsKey(props.getStrategy())) {
            throw new IllegalStateException("Unknown routing.strategy '" + props.getStrategy()
                    + "', available: " + this.strategies.keySet());
        }
    }

    public boolean knows(String strategy) {
        return strategy != null && strategies.containsKey(strategy);
    }

    public Set<String> strategyNames() {
        return strategies.keySet();
    }

    public static final String USER_SELECTED = "user-selected";

    /**
     * The user picked a concrete model/method: no strategy decides, but the model is validated against the request
     * and the decision is booked like any other (pool load accounting, metrics).
     *
     * @throws ApiException 400 for an unknown model, a model of another scale, or alpha input on a model without alpha
     */
    public RoutingDecision routeExplicit(String modelId, ImageFeatures features, int scale) {
        ModelInfo m = catalog.byId(modelId).orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST,
                "Unknown model '" + modelId + "'; see GET /api/v1/models"));
        if (m.scale() != scale) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Model '" + modelId + "' produces x" + m.scale()
                    + " but scaleFactor=" + scale + " was requested");
        }
        if (features != null && features.hasAlpha() && !m.alphaCapable()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Model '" + modelId + "' does not support images with transparency");
        }
        long cost = Math.round(catalog.costMs(m, features == null ? null : features.megapixels()));
        RoutingDecision d = new RoutingDecision(catalog.poolOf(m), m.id(), ModelCatalog.profileOf(m),
                "user selected " + m.displayName() + " (" + m.id() + ")", cost, USER_SELECTED);
        stateService.recordRouted(d.pool(), d.estimatedCostMs());
        meters.counter("routing.decisions", "strategy", USER_SELECTED, "pool", d.pool(), "model", d.modelId()).increment();
        log.info("Routed (explicit) -> pool={} model={} cost~{}ms", d.pool(), d.modelId(), d.estimatedCostMs());
        return d;
    }

    public RoutingDecision route(ImageFeatures features, int scale, Profile requested, String strategyOverride) {
        String targetName = strategyOverride != null ? strategyOverride : props.getStrategy();
        RoutingStrategy strategy = strategies.get(targetName);
        if (strategy == null) {
            throw new IllegalArgumentException("Unknown routing strategy: " + targetName);
        }

        SystemState state = stateService.current();
        RoutingDecision d = strategy.route(features, scale, state, requested);
        stateService.recordRouted(d.pool(), d.estimatedCostMs());

        meters.counter(
                "routing.decisions",
                "strategy", Objects.requireNonNullElse(d.strategy(), "unknown"),
                "pool", Objects.requireNonNullElse(d.pool(), "unknown"),
                "model", Objects.requireNonNullElse(d.modelId(), "unknown")
        ).increment();

        log.info("Routed -> pool={} model={} cost~{}ms ({})", d.pool(), d.modelId(), d.estimatedCostMs(), d.reason());
        return d;
    }
}