package com.upscaller.task_service.routing;

import org.junit.jupiter.api.Test;

import static com.upscaller.task_service.routing.RoutingTestSupport.photo;
import static com.upscaller.task_service.routing.RoutingTestSupport.state;
import static org.junit.jupiter.api.Assertions.*;

class LoadAwareRoutingStrategyTest {

    RoutingProperties props = new RoutingProperties();
    ModelCatalog catalog = RoutingTestSupport.catalog(props);
    FeatureBasedRoutingStrategy feature = new FeatureBasedRoutingStrategy(catalog, props);
    LoadAwareRoutingStrategy strategy = new LoadAwareRoutingStrategy(feature, catalog, props);

    static PoolState pool(String name, long depth, int consumers) {
        return new PoolState(name, depth, consumers, 10_000);
    }

    @Test
    void idleSystemBehavesLikeFeatureBased() {
        SystemState s = state(pool("fast", 0, 1), pool("standard", 0, 1), pool("heavy", 0, 1));
        RoutingDecision d = strategy.route(photo().edge(0.2).build(), 2, s);
        assertEquals("quality-x2", d.modelId());
        assertEquals("heavy", d.pool());
        assertEquals("load-aware", d.strategy());
    }

    @Test
    void fullHeavyQueueDowngradesToCheaperPoolAndSaysSo() {
        // 50 queued x 10 s / 1 consumer = 500 s >> 30 s threshold
        SystemState s = state(pool("fast", 0, 1), pool("standard", 2, 1), pool("heavy", 50, 1));
        RoutingDecision d = strategy.route(photo().edge(0.2).build(), 2, s);
        assertEquals("compact-x2", d.modelId());
        assertEquals("standard", d.pool());
        assertEquals(Profile.BALANCED, d.profile());
        assertTrue(d.reason().contains("load-aware"), d.reason());
        assertTrue(d.reason().contains("quality-x2 -> compact-x2"), d.reason());
    }

    @Test
    void cascadesToFastWhenStandardIsAlsoFull() {
        SystemState s = state(pool("fast", 0, 1), pool("standard", 100, 1), pool("heavy", 50, 1));
        RoutingDecision d = strategy.route(photo().edge(0.2).build(), 2, s);
        assertEquals("bicubic-x2", d.modelId());
        assertEquals("fast", d.pool());
    }

    @Test
    void skipsPoolsWithoutConsumers() {
        SystemState s = state(pool("fast", 0, 1), pool("standard", 0, 0), pool("heavy", 50, 1));
        assertEquals("bicubic-x2", strategy.route(photo().edge(0.2).build(), 2, s).modelId());
    }

    @Test
    void heavyPoolWithoutConsumersAndBacklogIsOverloaded() {
        SystemState s = state(pool("fast", 0, 1), pool("standard", 0, 1), pool("heavy", 3, 0));
        assertEquals("compact-x2", strategy.route(photo().edge(0.2).build(), 2, s).modelId());
    }

    @Test
    void explicitQualityIsNeverDowngraded() {
        SystemState s = state(pool("fast", 0, 1), pool("standard", 0, 1), pool("heavy", 50, 1));
        RoutingDecision d = strategy.route(photo().build(), 2, s, Profile.QUALITY);
        assertEquals("quality-x2", d.modelId());
        props.getLoadAware().setProtectExplicitQuality(false);
        assertEquals("compact-x2", strategy.route(photo().build(), 2, s, Profile.QUALITY).modelId());
    }

    @Test
    void noDowngradeBelowThreshold() {
        // 2 x 10s = 20s < 30s
        SystemState s = state(pool("fast", 0, 1), pool("standard", 0, 1), pool("heavy", 2, 1));
        assertEquals("quality-x2", strategy.route(photo().edge(0.2).build(), 2, s).modelId());
    }

    @Test
    void hysteresisPreventsFlapping() {
        PoolState idleStd = pool("standard", 0, 1);
        // enter: 4 x 10s = 40s > 30s
        assertEquals("compact-x2", strategy.route(photo().edge(0.2).build(), 2,
                state(idleStd, pool("heavy", 4, 1))).modelId());
        // 2 x 10s = 20s: below enter (30s) but above exit (15s) -> still overloaded
        assertEquals("compact-x2", strategy.route(photo().edge(0.2).build(), 2,
                state(idleStd, pool("heavy", 2, 1))).modelId());
        // 1 x 10s = 10s < 15s -> recovered
        assertEquals("quality-x2", strategy.route(photo().edge(0.2).build(), 2,
                state(idleStd, pool("heavy", 1, 1))).modelId());
        // and now 2 x 10s = 20s does not trigger again
        assertEquals("quality-x2", strategy.route(photo().edge(0.2).build(), 2,
                state(idleStd, pool("heavy", 2, 1))).modelId());
    }

    @Test
    void unknownStateMeansNoDowngrade() {
        assertEquals("quality-x2", strategy.route(photo().edge(0.2).build(), 2, SystemState.empty()).modelId());
    }

    @Test
    void waitEstimate() {
        assertEquals(0, new PoolState("p", 0, 0, 5).waitMs(1));
        assertEquals(Double.POSITIVE_INFINITY, new PoolState("p", 1, 0, 5).waitMs(1));
        assertEquals(15_000, new PoolState("p", 6, 2, 5000).waitMs(1), 1e-9);
        assertEquals(6, new PoolState("p", 6, 1, 0).waitMs(1), 1e-9);
    }
}
