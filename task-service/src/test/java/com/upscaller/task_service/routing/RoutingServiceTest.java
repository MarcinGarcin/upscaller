package com.upscaller.task_service.routing;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.upscaller.task_service.routing.RoutingTestSupport.photo;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

class RoutingServiceTest {

    RoutingProperties props = new RoutingProperties();
    ModelCatalog catalog = RoutingTestSupport.catalog(props);
    SystemStateService stateService = mock(SystemStateService.class);
    SimpleMeterRegistry meters = new SimpleMeterRegistry();
    List<RoutingStrategy> all = List.of(new StaticRoutingStrategy(catalog, props),
            new RoundRobinRoutingStrategy(catalog, props), new FeatureBasedRoutingStrategy(catalog, props));

    @Test
    void usesConfiguredStrategyAndRecordsMetrics() {
        props.setStrategy("feature-based");
        when(stateService.current()).thenReturn(SystemState.empty());
        RoutingService s = new RoutingService(all, props, stateService, meters, catalog);

        RoutingDecision d = s.route(photo().edge(0.3).build(), 2, null, null);

        assertEquals("quality-x2", d.modelId());
        assertEquals(1.0, meters.get("routing.decisions").tags("strategy", "feature-based", "pool", "heavy",
                "model", "quality-x2").counter().count());
        verify(stateService).recordRouted("heavy", d.estimatedCostMs());
    }

    @Test
    void perRequestStrategyOverride() {
        props.setStrategy("feature-based");
        when(stateService.current()).thenReturn(SystemState.empty());
        RoutingService s = new RoutingService(all, props, stateService, meters, catalog);

        RoutingDecision d = s.route(photo().edge(0.3).build(), 2, null, "static");
        assertEquals("compact-x2", d.modelId());
        assertEquals("static", d.strategy());
        assertTrue(s.knows("round-robin"));
        assertFalse(s.knows("magic"));
    }

    @Test
    void unknownConfiguredStrategyFailsFast() {
        props.setStrategy("magic");
        assertThrows(IllegalStateException.class, () -> new RoutingService(all, props, stateService, meters, catalog));
    }

    @Test
    void explicitProfileIsHonoured() {
        props.setStrategy("static");
        when(stateService.current()).thenReturn(SystemState.empty());
        RoutingService s = new RoutingService(all, props, stateService, meters, catalog);
        assertEquals("bicubic-x4", s.route(null, 4, Profile.FAST, null).modelId());
        verify(stateService, atLeastOnce()).recordRouted(anyString(), anyLong());
    }

    @Test
    void explicitModelIsValidatedBookedAndNotRoutedByAStrategy() {
        props.setStrategy("static");
        RoutingService s = new RoutingService(all, props, stateService, meters, catalog);

        RoutingDecision d = s.routeExplicit("lanczos-x2", photo().build(), 2);
        assertEquals("lanczos-x2", d.modelId());
        assertEquals("fast", d.pool());
        assertEquals(Profile.FAST, d.profile());
        assertEquals(RoutingService.USER_SELECTED, d.strategy());
        assertTrue(d.reason().startsWith("user selected"), d.reason());
        verify(stateService).recordRouted("fast", d.estimatedCostMs());
        verifyNoMoreInteractions(ignoreStubs(stateService));

        assertEquals("heavy", s.routeExplicit("quality-x4", null, 4).pool());
    }

    @Test
    void explicitModelRejectsUnknownWrongScaleAndAlphaProblems() {
        props.setStrategy("static");
        RoutingService s = new RoutingService(all, props, stateService, meters, catalog);

        var unknown = assertThrows(com.upscaller.task_service.error.ApiException.class,
                () -> s.routeExplicit("magic-x2", null, 2));
        assertEquals(org.springframework.http.HttpStatus.BAD_REQUEST, unknown.getStatus());
        assertTrue(unknown.getMessage().contains("magic-x2"));

        var wrongScale = assertThrows(com.upscaller.task_service.error.ApiException.class,
                () -> s.routeExplicit("compact-x4", null, 2));
        assertTrue(wrongScale.getMessage().contains("x4") && wrongScale.getMessage().contains("scaleFactor=2"));

        ModelCatalog noAlpha = new ModelCatalog(props, List.of(
                new ModelInfo("legacy-x2", 2, "legacy", "any", "fp32", 100.0, null, null, false)));
        RoutingService s2 = new RoutingService(all, props, stateService, meters, noAlpha);
        assertThrows(com.upscaller.task_service.error.ApiException.class,
                () -> s2.routeExplicit("legacy-x2", photo().alpha().build(), 2));
        assertEquals("legacy-x2", s2.routeExplicit("legacy-x2", photo().build(), 2).modelId());
    }

    private static String anyString() {
        return org.mockito.ArgumentMatchers.anyString();
    }
}
