package com.upscaller.inference_worker.inference;

import ai.onnxruntime.OrtEnvironment;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.upscaller.inference_worker.config.WorkerProperties;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;

/** Builds a registry from a temporary models dir backed by the tiny box-x2 test models. */
public final class TestModels {

    public static final String MANIFEST = """
            {"version":1,"models":[
             {"id":"compact-x2","file":"compact-x2.onnx","scale":2,"family":"compact","inputRange":1.0,"tileSize":256,"contentType":"any"},
             {"id":"anime-x2","file":"anime-x2.onnx","scale":2,"family":"anime","inputRange":1.0,"tileSize":256,"contentType":"illustration"},
             {"id":"quality-x2","file":"quality-x2.onnx","scale":2,"family":"quality","inputRange":1.0,"tileSize":128,"contentType":"photo","unknownField":1},
             {"id":"quality-x4","file":"quality-x4.onnx","scale":4,"family":"quality","inputRange":1.0,"tileSize":128},
             {"id":"swin2sr-x2","file":"swin2sr-x2.onnx","scale":2,"family":"swin2sr","type":"neural","inputRange":1.0,"tileSize":64,"inputMultiple":8},
             {"id":"nearest-x2","file":null,"scale":2,"family":"nearest","type":"classical"},
             {"id":"lanczos-x2","file":null,"scale":2,"family":"lanczos","type":"classical"},
             {"id":"bogus-x2","file":null,"scale":2,"family":"warp","type":"classical"},
             {"id":"bicubic-x2","file":null,"scale":2,"family":"bicubic"},
             {"id":"bicubic-x4","file":null,"scale":4,"family":"bicubic"}]}
            """;

    private TestModels() {
    }

    public static WorkerProperties propsFor(Path dir) throws IOException {
        Path src = Paths.get("src/test/resources/models/box-x2-r1.onnx");
        for (String n : new String[]{"compact-x2", "anime-x2", "quality-x2"}) {
            Files.copy(src, dir.resolve(n + ".onnx"), StandardCopyOption.REPLACE_EXISTING);
        }
        Files.copy(Paths.get("src/test/resources/models/box-x2-mult8.onnx"), dir.resolve("swin2sr-x2.onnx"),
                StandardCopyOption.REPLACE_EXISTING);
        Files.writeString(dir.resolve("manifest.json"), MANIFEST);
        WorkerProperties props = new WorkerProperties();
        props.setModelsDir(dir.toString());
        return props;
    }

    public static ModelRegistry registry(WorkerProperties props) {
        ModelRegistry r = new ModelRegistry(OrtEnvironment.getEnvironment(), props, new ObjectMapper());
        r.init();
        return r;
    }
}
