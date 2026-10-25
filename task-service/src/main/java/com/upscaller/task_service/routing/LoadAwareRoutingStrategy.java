package com.upscaller.task_service.routing;

import com.upscaller.task_service.analysis.ImageFeatures;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Decorates {@link FeatureBasedRoutingStrategy}: if the preferred pool's estimated wait
 * ({@code (queueDepth + inFlight) x avgCost / consumers}) exceeds {@code routing.load-aware.wait-threshold-ms},
 * the task moves to a cheaper model on a pool that is not overloaded.
 * <p>
 * Anti-flapping: a pool becomes "overloaded" above the threshold and only recovers below
 * {@code threshold x hysteresis-ratio}. Explicit QUALITY requests are never downgraded
 * (unless {@code protect-explicit-quality=false}).
 * Tracks metrics and autoscaler maxReplicas context (TH-02, TH-06).
 */
@Component
public class LoadAwareRoutingStrategy implements RoutingStrategy {

    private final FeatureBasedRoutingStrategy delegate;
    private final ModelCatalog catalog;
    private final RoutingProperties.LoadAware cfg;
    private final MeterRegistry meterRegistry;
    private final Set<String> overloaded = ConcurrentHashMap.newKeySet();

    @Autowired
    public LoadAwareRoutingStrategy(FeatureBasedRoutingStrategy delegate, ModelCatalog catalog,
                                   RoutingProperties props, @Autowired(required = false) MeterRegistry meterRegistry) {
        this.delegate = delegate;
        this.catalog = catalog;
        this.cfg = props.getLoadAware();
        this.meterRegistry = meterRegistry;
    }

    public LoadAwareRoutingStrategy(FeatureBasedRoutingStrategy delegate, ModelCatalog catalog, RoutingProperties props) {
        this(delegate, catalog, props, null);
    }

    @Override
    public String name() {
        return "load-aware";
    }

    @Override
    public RoutingDecision route(ImageFeatures f, int scale, SystemState state, Profile requested) {
        RoutingDecision base = delegate.route(f, scale, state, requested);
        base = new RoutingDecision(base.pool(), base.modelId(), base.profile(), base.reason(),
                base.estimatedCostMs(), name());
        if (requested == Profile.QUALITY && cfg.isProtectExplicitQuality()) {
            return base;
        }
        PoolState preferred = state.pool(base.pool());
        if (preferred == null || !isOverloaded(preferred, base.estimatedCostMs())) {
            return base;
        }
        ModelInfo current = catalog.byId(base.modelId()).orElse(null);
        if (current == null) {
            return base;
        }
        double mp = f == null ? 1.0 : f.megapixels();
        List<ModelInfo> candidates = new ArrayList<>(
                catalog.cheaperThan(current, scale, mp, f != null && f.hasAlpha()));
        double baseWait = preferred.waitMs(base.estimatedCostMs());

        ModelInfo best = null;
        ModelInfo leastBad = null;
        double leastBadWait = baseWait;
        for (ModelInfo c : candidates) { // most expensive (= best quality) first
            PoolState ps = state.pool(catalog.poolOf(c));
            if (ps != null && !ps.served()) {
                continue; // nobody would process it
            }
            long cost = Math.round(catalog.costMs(c, mp));
            if (ps == null || !isOverloaded(ps, cost)) {
                best = c;
                break;
            }
            double wait = ps.waitMs(cost);
            if (wait < leastBadWait) {
                leastBad = c;
                leastBadWait = wait;
            }
        }
        if (best == null) {
            best = leastBad;
        }
        if (best == null) {
            return base.withReason(base.reason() + "; load-aware: pool '" + base.pool()
                    + "' overloaded but no better alternative");
        }
        long cost = Math.round(catalog.costMs(best, mp));
        int max = cfg.getMaxReplicas() != null ? cfg.getMaxReplicas().getOrDefault(preferred.pool(), Integer.MAX_VALUE) : Integer.MAX_VALUE;
        String maxNote = preferred.consumers() >= max ? " (pool hit maxReplicas " + max + ")" : "";
        String reason = String.format("load-aware: pool '%s' estimated wait %s > %.0f ms%s; downgraded %s -> %s (%s)",
                base.pool(), fmt(baseWait), cfg.getWaitThresholdMs(), maxNote, base.modelId(), best.id(), base.reason());

        if (meterRegistry != null && !best.id().equals(base.modelId())) {
            Counter.builder("routing.downgrades.total")
                    .tags("from", base.modelId(), "to", best.id())
                    .description("Total number of load-aware model downgrades")
                    .register(meterRegistry)
                    .increment();
        }

        return new RoutingDecision(catalog.poolOf(best), best.id(), ModelCatalog.profileOf(best), reason, cost, name());
    }

    private static String fmt(double ms) {
        return Double.isInfinite(ms) ? "unbounded" : Math.round(ms) + " ms";
    }

    /** Schmitt-trigger overload detection per pool. */
    boolean isOverloaded(PoolState ps, double fallbackCostMs) {
        double wait = ps.waitMs(fallbackCostMs);
        double enter = cfg.getWaitThresholdMs();
        double exit = enter * cfg.getHysteresisRatio();
        if (overloaded.contains(ps.pool())) {
            if (wait < exit) {
                overloaded.remove(ps.pool());
                return false;
            }
            return true;
        }
        if (wait > enter) {
            overloaded.add(ps.pool());
            return true;
        }
        return false;
    }
}
