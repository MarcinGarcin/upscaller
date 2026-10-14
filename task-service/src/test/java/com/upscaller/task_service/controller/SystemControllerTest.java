package com.upscaller.task_service.controller;

import com.upscaller.task_service.config.SecurityConfig;
import com.upscaller.task_service.service.SystemStatusService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(SystemController.class)
@Import(SecurityConfig.class)
class SystemControllerTest {

    @Autowired
    MockMvc mvc;
    @MockBean
    SystemStatusService service;
    @MockBean
    JwtDecoder decoder;

    @Test
    void returnsStatusForAuthenticatedUsersOnly() throws Exception {
        when(service.status()).thenReturn(new SystemStatusService.Status(Instant.now(), "load-aware",
                List.of(new SystemStatusService.Pool("fast", "upscale.tasks.fast", 2, 1, 10, 20.0)),
                Map.of("PENDING", 2L), 3, 0.6, 1500.0));
        mvc.perform(get("/api/v1/system/status")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/system/status").with(jwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pools[0].queueDepth").value(2))
                .andExpect(jsonPath("$.pools[0].workers").value(1))
                .andExpect(jsonPath("$.tasksPerMinute").value(0.6));
    }
}
