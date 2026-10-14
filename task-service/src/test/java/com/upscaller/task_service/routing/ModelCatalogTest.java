package com.upscaller.task_service.routing;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ModelCatalogTest {

    @TempDir
    Path dir;

    @Test
    void readsManifestAndIgnoresUnknownFields() throws IOException {
        Path f = dir.resolve("manifest.json");
        Files.writeString(f, """
                {"version":1,"models":[
                 {"id":"compact-x2","file":"c.onnx","scale":2,"family":"compact","contentType":"any","precision":"fp32",
                  "expectedCost":1000.0,"costA":2000.0,"costB":10.0,"sha256":"x","future":true},
                 {"id":"compact-x2-fp16","file":"c16.onnx","scale":2,"family":"compact","precision":"fp16"},
                 {"id":"bicubic-x2","file":null,"scale":2,"family":"bicubic","precision":"fp32"}]}
                """);
        RoutingProperties p = new RoutingProperties();
        p.setManifestPath(f.toString());
        ModelCatalog c = new ModelCatalog(p, new ObjectMapper());
        c.load();

        assertEquals(3, c.all().size());
        assertEquals("compact-x2", c.find("compact", 2).orElseThrow().id()); // fp32 preferred
        assertEquals(2010, c.costMs(c.byId("compact-x2").orElseThrow(), 1.0), 1e-9);
        assertEquals("fast", c.poolOf(c.byId("bicubic-x2").orElseThrow()));
        assertTrue(c.find("quality", 2).isEmpty());
    }

    @Test
    void missingOrBrokenManifestFallsBackToBuiltIn() throws IOException {
        RoutingProperties p = new RoutingProperties();
        p.setManifestPath(dir.resolve("nope.json").toString());
        ModelCatalog c = new ModelCatalog(p, new ObjectMapper());
        c.load();
        assertTrue(c.find("quality", 4).isPresent());

        Path bad = dir.resolve("bad.json");
        Files.writeString(bad, "{ not json");
        p.setManifestPath(bad.toString());
        ModelCatalog c2 = new ModelCatalog(p, new ObjectMapper());
        c2.load();
        assertTrue(c2.find("compact", 2).isPresent());
    }

    @Test
    void cheaperModelsAreOrderedMostExpensiveFirst() {
        ModelCatalog c = RoutingTestSupport.catalog(new RoutingProperties());
        var quality = c.find("quality", 2).orElseThrow();
        var cheaper = c.cheaperThan(quality, 2, 1.0, false).stream().map(ModelInfo::id).toList();
        // automatic routing never falls back to nearest/bilinear/lanczos: those are explicit user choices
        assertEquals(java.util.List.of("compact-x2", "anime-x2", "bicubic-x2"), cheaper);
    }

    @Test
    void profileMapping() {
        ModelCatalog c = RoutingTestSupport.catalog(new RoutingProperties());
        assertEquals(Profile.FAST, ModelCatalog.profileOf(c.find("bicubic", 2).orElseThrow()));
        assertEquals(Profile.BALANCED, ModelCatalog.profileOf(c.find("anime", 2).orElseThrow()));
        assertEquals(Profile.QUALITY, ModelCatalog.profileOf(c.find("quality", 2).orElseThrow()));
        assertEquals(Profile.FAST, ModelCatalog.profileOf(c.find("lanczos", 4).orElseThrow()));
        assertEquals(Profile.QUALITY, ModelCatalog.profileOf(
                new ModelInfo("swin2sr-x2", 2, "swin2sr", "any", "fp32", null, null, null, true)));
        assertEquals(Profile.BALANCED, ModelCatalog.profileOf(
                new ModelInfo("edsr-x2", 2, "edsr", "any", "fp32", null, null, null, true)));
        assertNull(Profile.parse(" "));
        assertEquals(Profile.FAST, Profile.parse("fast"));
        assertThrows(IllegalArgumentException.class, () -> Profile.parse("x"));
    }

    @Test
    void poolsOfNewFamiliesAndKinds() {
        ModelCatalog c = RoutingTestSupport.catalog(new RoutingProperties());
        assertEquals("fast", c.poolOf(c.find("nearest", 2).orElseThrow()));
        assertEquals("fast", c.poolOf(c.find("lanczos", 2).orElseThrow()));
        assertEquals("standard", c.poolOf(new ModelInfo("edsr-x2", 2, "edsr", "any", "fp32", null, null, null, true)));
        assertEquals("heavy", c.poolOf(new ModelInfo("swin2sr-x4", 4, "swin2sr", "any", "fp32", null, null, null, true)));
        assertEquals("classical", c.find("bilinear", 2).orElseThrow().kind());
        assertEquals("neural", c.find("compact", 2).orElseThrow().kind());
        assertEquals("classical", new ModelInfo("x", 2, "whatever", "any", "fp32", null, null, null, true,
                null, "classical", null, null, null, null, null, null, null).kind());
    }

    @Test
    void manifestWithDescriptiveFieldsIsParsed(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        java.nio.file.Path f = dir.resolve("m.json");
        java.nio.file.Files.writeString(f, """
                {"version":1,"models":[{"id":"swin2sr-x2","scale":2,"family":"swin2sr","name":"Swin2SR","type":"neural",
                 "description":"d","license":"Apache-2.0","paper":"p","trainedOn":"t","source":"s","sourceUrl":"u",
                 "conversion":"imported-onnx","inputMultiple":8,"file":"x.onnx","somethingNew":1}]}""");
        RoutingProperties p = new RoutingProperties();
        p.setManifestPath(f.toString());
        ModelCatalog c = new ModelCatalog(p, new ObjectMapper());
        c.load();
        ModelInfo m = c.byId("swin2sr-x2").orElseThrow();
        assertEquals("Swin2SR", m.displayName());
        assertEquals("Apache-2.0", m.license());
        assertEquals("imported-onnx", m.conversion());
    }
}
