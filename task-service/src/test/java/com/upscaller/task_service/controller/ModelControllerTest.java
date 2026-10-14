package com.upscaller.task_service.controller;

import com.upscaller.task_service.config.SecurityConfig;
import com.upscaller.task_service.routing.ModelCatalog;
import com.upscaller.task_service.routing.ModelInfo;
import com.upscaller.task_service.routing.RoutingProperties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ModelController.class)
@Import({SecurityConfig.class, ModelControllerTest.Config.class})
class ModelControllerTest {

    @TestConfiguration
    static class Config {
        @Bean
        ModelCatalog catalog() {
            ModelInfo lanczos = new ModelInfo("lanczos-x2", 2, "lanczos", "any", "fp32", 50.0, null, null, true,
                    "Lanczos-3", "classical", "Windowed sinc", "n/a", null, null, null, null, "none");
            ModelInfo bicubic4 = new ModelInfo("bicubic-x4", 4, "bicubic", "any", "fp32", 30.0, null, null, true);
            ModelInfo swin = new ModelInfo("swin2sr-x2", 2, "swin2sr", "any", "fp32", 85000.0, null, null, true,
                    "Swin2SR", "neural", "Transformer", "Apache-2.0", "arXiv:2209.11345", "DF2K", "swin.onnx",
                    "https://example/model.onnx", "imported-onnx");
            ModelInfo compact = new ModelInfo("compact-x2", 2, "compact", "any", "fp32", 5000.0, 12000.0, 0.0, true);
            return new ModelCatalog(new RoutingProperties(), List.of(swin, compact, lanczos, bicubic4));
        }
    }

    @Autowired
    MockMvc mvc;
    @MockBean
    JwtDecoder decoder;

    @Test
    void requiresAuthentication() throws Exception {
        mvc.perform(get("/api/v1/models")).andExpect(status().isUnauthorized());
    }

    @Test
    void listsClassicalFirstThenNeuralByCostWithMetadata() throws Exception {
        mvc.perform(get("/api/v1/models").with(jwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(4))
                .andExpect(jsonPath("$[0].id").value("bicubic-x4"))   // classical, 30 ms/MP
                .andExpect(jsonPath("$[1].id").value("lanczos-x2"))   // classical, 50 ms/MP
                .andExpect(jsonPath("$[0].type").value("classical"))
                .andExpect(jsonPath("$[2].id").value("compact-x2"))   // neural by cost
                .andExpect(jsonPath("$[3].id").value("swin2sr-x2"));
    }

    @Test
    void filtersByScaleAndType() throws Exception {
        mvc.perform(get("/api/v1/models").param("scale", "2").with(jwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].id").value("lanczos-x2"))
                .andExpect(jsonPath("$[1].id").value("compact-x2"))   // 12000 ms/MP (calibrated) < swin
                .andExpect(jsonPath("$[2].id").value("swin2sr-x2"))
                .andExpect(jsonPath("$[2].name").value("Swin2SR"))
                .andExpect(jsonPath("$[2].type").value("neural"))
                .andExpect(jsonPath("$[2].pool").value("heavy"))
                .andExpect(jsonPath("$[2].profile").value("QUALITY"))
                .andExpect(jsonPath("$[2].license").value("Apache-2.0"))
                .andExpect(jsonPath("$[2].conversion").value("imported-onnx"))
                .andExpect(jsonPath("$[2].costMsPerMp").value(85000))
                .andExpect(jsonPath("$[1].name").value("compact-x2")); // no manifest name -> id
        mvc.perform(get("/api/v1/models").param("type", "classical").with(jwt()))
                .andExpect(jsonPath("$.length()").value(2));
    }
}
