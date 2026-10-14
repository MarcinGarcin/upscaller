package com.upscaller.task_service.routing;

import com.upscaller.task_service.analysis.ImageFeatures;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.stream.Stream;

import static com.upscaller.task_service.routing.RoutingTestSupport.photo;
import static org.junit.jupiter.api.Assertions.*;

class RoutingStrategiesTest {

    RoutingProperties props = new RoutingProperties();
    ModelCatalog catalog = RoutingTestSupport.catalog(props);
    FeatureBasedRoutingStrategy feature = new FeatureBasedRoutingStrategy(catalog, props);

    // name, features, scale, expected model, expected pool
    static Stream<Arguments> featureRules() {
        return Stream.of(
                Arguments.of("tiny image -> bicubic/fast", photo().size(100, 100).build(), 2, "bicubic-x2", "fast"),
                Arguments.of("very flat & edge-free -> bicubic", photo().flat(0.95).edge(0.001).colors(5).build(), 4, "bicubic-x4", "fast"),
                Arguments.of("flat + small palette -> anime", photo().flat(0.6).colors(300).edge(0.05).build(), 2, "anime-x2", "standard"),
                Arguments.of("flat but rich palette is not an illustration", photo().flat(0.6).colors(8000).build(), 2, "compact-x2", "standard"),
                Arguments.of("large image never heavy", photo().size(3000, 2000).edge(0.2).noise(10).build(), 2, "compact-x2", "standard"),
                Arguments.of("detailed photo -> quality/heavy", photo().edge(0.12).build(), 2, "quality-x2", "heavy"),
                Arguments.of("noisy photo -> quality/heavy", photo().noise(6).build(), 4, "quality-x4", "heavy"),
                Arguments.of("ordinary photo -> compact", photo().build(), 4, "compact-x4", "standard"),
                Arguments.of("unknown features -> compact", null, 2, "compact-x2", "standard"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("featureRules")
    void featureBasedRules(String name, ImageFeatures f, int scale, String model, String pool) {
        RoutingDecision d = feature.route(f, scale, SystemState.empty());
        assertEquals(model, d.modelId(), d.reason());
        assertEquals(pool, d.pool());
        assertEquals("feature-based", d.strategy());
        assertFalse(d.reason().isBlank());
        assertTrue(d.estimatedCostMs() >= 1);
    }

    @Test
    void thresholdBoundaries() {
        double edge = props.getFeature().getHeavyEdgeDensity();
        assertEquals("quality-x2", feature.route(photo().edge(edge).build(), 2, SystemState.empty()).modelId());
        assertEquals("compact-x2", feature.route(photo().edge(edge - 0.001).build(), 2, SystemState.empty()).modelId());
        double mp = props.getFeature().getLargeMegapixels();
        // exactly at the large threshold: standard even though detailed
        int side = (int) Math.ceil(Math.sqrt(mp * 1e6));
        assertEquals("compact-x2", feature.route(photo().size(side, side).edge(0.5).build(), 2, SystemState.empty()).modelId());
    }

    @Test
    void alphaImagesAvoidEnginesWithoutAlphaSupport() {
        List<ModelInfo> models = new java.util.ArrayList<>(ModelCatalog.defaults());
        models.replaceAll(m -> m.id().equals("quality-x2")
                ? new ModelInfo(m.id(), m.scale(), m.family(), m.contentType(), m.precision(), m.expectedCost(), null, null, false) : m);
        ModelCatalog c = new ModelCatalog(props, models);
        FeatureBasedRoutingStrategy s = new FeatureBasedRoutingStrategy(c, props);

        assertEquals("quality-x2", s.route(photo().edge(0.2).build(), 2, SystemState.empty()).modelId());
        RoutingDecision d = s.route(photo().edge(0.2).alpha().build(), 2, SystemState.empty());
        assertEquals("compact-x2", d.modelId());
        assertTrue(d.reason().contains("alpha"));
    }

    @Test
    void explicitProfileOverridesFeatures() {
        ImageFeatures flat = photo().size(50, 50).build();
        assertEquals("quality-x2", feature.route(flat, 2, SystemState.empty(), Profile.QUALITY).modelId());
        assertEquals("bicubic-x2", feature.route(photo().edge(0.3).build(), 2, SystemState.empty(), Profile.FAST).modelId());
        RoutingDecision b = feature.route(photo().edge(0.3).build(), 4, SystemState.empty(), Profile.BALANCED);
        assertEquals("compact-x4", b.modelId());
        assertEquals(Profile.BALANCED, b.profile());
        assertTrue(b.reason().contains("requested"));
    }

    @Test
    void staticStrategyAlwaysUsesDefaultModel() {
        StaticRoutingStrategy s = new StaticRoutingStrategy(catalog, props);
        for (ImageFeatures f : new ImageFeatures[]{photo().size(10, 10).build(), photo().edge(0.5).build(), null}) {
            RoutingDecision d = s.route(f, 4, SystemState.empty());
            assertEquals("compact-x4", d.modelId());
            assertEquals("standard", d.pool());
            assertEquals("static", d.strategy());
        }
    }

    @Test
    void roundRobinCyclesThroughFamilies() {
        RoundRobinRoutingStrategy s = new RoundRobinRoutingStrategy(catalog, props);
        List<String> got = Stream.of(1, 2, 3, 4, 5, 6).map(i -> s.route(photo().build(), 2, SystemState.empty()).modelId()).toList();
        assertEquals(List.of("bicubic-x2", "compact-x2", "quality-x2", "bicubic-x2", "compact-x2", "quality-x2"), got);
    }

    @Test
    void roundRobinSkipsFamiliesWithoutModel() {
        props.getRoundRobin().setFamilies(List.of("nonexistent", "compact"));
        RoundRobinRoutingStrategy s = new RoundRobinRoutingStrategy(catalog, props);
        assertEquals("compact-x2", s.route(null, 2, SystemState.empty()).modelId());
        assertEquals("compact-x2", s.route(null, 2, SystemState.empty()).modelId());
    }

    @Test
    void costEstimateUsesLatencyModelWhenPresent() {
        ModelInfo m = new ModelInfo("m", 2, "compact", "any", "fp32", 1000.0, 2000.0, 50.0, true);
        assertEquals(4050, m.estimateMs(2.0, 30), 1e-9);
        ModelInfo n = new ModelInfo("n", 2, "compact", "any", "fp32", 1000.0, null, null, true);
        assertEquals(2000, n.estimateMs(2.0, 30), 1e-9);
        ModelInfo b = new ModelInfo("b", 2, "bicubic", "any", "fp32", null, null, null, true);
        assertEquals(60, b.estimateMs(2.0, 30), 1e-9);
    }
}
