package com.upscaller.inference_worker.inference;

import com.upscaller.inference_worker.config.WorkerProperties;
import com.upscaller.inference_worker.error.PermanentProcessingException;
import com.upscaller.inference_worker.model.Profile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class EngineSelectorTest {

    @TempDir
    Path dir;
    WorkerProperties props;
    ModelRegistry registry;
    EngineSelector selector;

    @BeforeEach
    void setUp() throws IOException {
        props = TestModels.propsFor(dir);
        registry = TestModels.registry(props);
        selector = new EngineSelector(registry, props);
    }

    @AfterEach
    void tearDown() {
        registry.close();
    }

    @Test
    void registryLoadsAllManifestModelsThatHaveFiles() {
        // quality-x4 has no file -> skipped; bicubic is always routable
        List<String> ids = registry.all().stream().map(r -> r.info().id()).toList();
        // "bogus-x2" is declared classical with an unknown family: skipped, not fatal
        assertEquals(List.of("compact-x2", "anime-x2", "quality-x2", "swin2sr-x2", "nearest-x2", "lanczos-x2",
                "bicubic-x2", "bicubic-x4"), ids);
    }

    @Test
    void explicitClassicalMethodsAndTransformerAreSelectable() {
        var nearest = selector.select("nearest-x2", null, 2).registered();
        assertInstanceOf(ClassicalUpscaleEngine.class, nearest.engine());
        assertEquals(ClassicalUpscaleEngine.Method.NEAREST, ((ClassicalUpscaleEngine) nearest.engine()).method());
        var lanczos = selector.select("lanczos-x2", Profile.QUALITY, 2).registered(); // explicit model wins over the profile
        assertEquals(ClassicalUpscaleEngine.Method.LANCZOS, ((ClassicalUpscaleEngine) lanczos.engine()).method());
        var swin = selector.select("swin2sr-x2", null, 2).registered();
        assertInstanceOf(OnnxUpscaleEngine.class, swin.engine());
        assertEquals(8, swin.info().multiple());
        // the multiple-of-8 model works on an odd-sized image through the registry
        assertEquals(74, swin.engine().upscale(new java.awt.image.BufferedImage(37, 29, java.awt.image.BufferedImage.TYPE_INT_RGB), 2).getWidth());
    }

    @Test
    void fastProfileUsesBicubic() {
        var sel = selector.select(null, Profile.FAST, 2);
        assertEquals(ClassicalUpscaleEngine.Method.BICUBIC, ((ClassicalUpscaleEngine) sel.registered().engine()).method());
        assertFalse(sel.downgraded());
    }

    @Test
    void qualityProfileUsesHeavyOnnxModel() {
        var sel = selector.select(null, Profile.QUALITY, 2);
        assertEquals("quality-x2", sel.registered().info().id());
        assertInstanceOf(OnnxUpscaleEngine.class, sel.registered().engine());
    }

    @Test
    void defaultProfileIsBalanced() {
        assertEquals("compact-x2", selector.select(null, null, 2).registered().info().id());
    }

    @Test
    void explicitModelWinsOverProfile() {
        assertEquals("anime-x2", selector.select("anime-x2", Profile.FAST, 2).registered().info().id());
    }

    @Test
    void missingModelIsPermanentFailureWithClearMessage() {
        var e = assertThrows(PermanentProcessingException.class, () -> selector.select("nope-x2", null, 2));
        assertTrue(e.getMessage().contains("nope-x2"));
        assertTrue(e.getMessage().contains("compact-x2"));
    }

    @Test
    void scaleMismatchIsPermanentFailure() {
        assertThrows(PermanentProcessingException.class, () -> selector.select("compact-x2", null, 4));
    }

    @Test
    void missingProfileEngineFailsWithoutDowngrade() {
        // no quality model at x4 loaded
        assertThrows(PermanentProcessingException.class, () -> selector.select(null, Profile.QUALITY, 4));
    }

    @Test
    void downgradeWhenEnabled() {
        props.setFallbackDowngrade(true);
        var q = selector.select(null, Profile.QUALITY, 4);
        assertEquals("bicubic-x4", q.registered().info().id());
        assertTrue(q.downgraded());
        var m = selector.select("nope-x2", Profile.QUALITY, 2);
        assertEquals("quality-x2", m.registered().info().id());
        assertTrue(m.downgraded());
    }

    @Test
    void workerModelsSelectionLimitsLoadedModels() throws IOException {
        WorkerProperties p = TestModels.propsFor(dir);
        p.setModels(List.of("bicubic", "compact-x2"));
        ModelRegistry r = TestModels.registry(p);
        try {
            assertEquals(List.of("compact-x2", "bicubic-x2", "bicubic-x4"),
                    r.all().stream().map(x -> x.info().id()).toList());
        } finally {
            r.close();
        }
    }

    @Test
    void legacyFallbackWithoutManifest(@TempDir Path empty) throws IOException {
        java.nio.file.Files.copy(java.nio.file.Paths.get("src/test/resources/models/box-x2-r1.onnx"),
                empty.resolve("compact-x2.onnx"));
        WorkerProperties p = new WorkerProperties();
        p.setModelsDir(empty.toString());
        ModelRegistry r = TestModels.registry(p);
        try {
            assertTrue(r.get("compact-x2").isPresent());
            assertTrue(r.get("bicubic-x4").isPresent());
        } finally {
            r.close();
        }
    }
}
