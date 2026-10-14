package com.upscaller.task_service.controller;

import com.upscaller.task_service.config.SecurityConfig;
import com.upscaller.task_service.dto.TaskCreateResponse;
import com.upscaller.task_service.dto.TaskResponse;
import com.upscaller.task_service.domain.TaskEntity;
import com.upscaller.task_service.domain.TaskStatus;
import com.upscaller.task_service.error.GlobalExceptionHandler;
import com.upscaller.task_service.routing.Profile;
import com.upscaller.task_service.routing.RoutingProperties;
import com.upscaller.task_service.routing.RoutingService;
import com.upscaller.task_service.service.TaskService;
import com.upscaller.task_service.validation.UploadValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(TaskController.class)
@Import({SecurityConfig.class, GlobalExceptionHandler.class, UploadValidator.class, RoutingProperties.class})
class TaskControllerTest {

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0};

    @Autowired
    MockMvc mvc;
    @Autowired
    RoutingProperties routingProperties;
    @MockBean
    TaskService taskService;
    @MockBean
    com.upscaller.task_service.service.TaskEventService eventService;
    @MockBean
    RoutingService routingService;
    @MockBean
    JwtDecoder jwtDecoder;

    @BeforeEach
    void setUp() {
        routingProperties.setAllowStrategyOverride(true);
        when(routingService.knows("static")).thenReturn(true);
        when(taskService.createTask(any(), any(), any(), any(), any()))
                .thenReturn(new TaskCreateResponse(UUID.randomUUID(), "PENDING", "ok"));
    }

    private MockHttpServletRequestBuilder upload(String scope, String... extra) {
        MockHttpServletRequestBuilder b = multipart("/api/v1/tasks")
                .file(new MockMultipartFile("file", "a.png", "image/png", PNG)).param("scaleFactor", "2");
        for (int i = 0; i < extra.length; i += 2) {
            b.param(extra[i], extra[i + 1]);
        }
        return b.with(jwt().jwt(j -> j.subject("alice").claim("scope", scope)));
    }

    @Test
    void profileIsPassedToService() throws Exception {
        mvc.perform(upload("ROLE_USER", "profile", "quality")).andExpect(status().isAccepted());
        verify(taskService).createTask(any(), any(), eq(2), eq("alice"),
                eq(new TaskService.Options(Profile.QUALITY, null)));
    }

    @Test
    void modelIdIsPassedToService() throws Exception {
        mvc.perform(upload("ROLE_USER", "modelId", " lanczos-x2 ")).andExpect(status().isAccepted());
        verify(taskService).createTask(any(), any(), eq(2), eq("alice"),
                eq(new TaskService.Options(null, null, "lanczos-x2")));
    }

    @Test
    void modelIdCannotBeCombinedWithProfileOrStrategy() throws Exception {
        mvc.perform(upload("ROLE_USER", "modelId", "lanczos-x2", "profile", "fast"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("cannot be combined")));
        mvc.perform(upload("ROLE_ADMIN", "modelId", "lanczos-x2", "strategy", "static")).andExpect(status().isBadRequest());
        verify(taskService, never()).createTask(any(), any(), any(), any(), any());
    }

    @Test
    void blankModelIdMeansAutomatic() throws Exception {
        mvc.perform(upload("ROLE_USER", "modelId", "  ", "profile", "fast")).andExpect(status().isAccepted());
        verify(taskService).createTask(any(), any(), eq(2), eq("alice"), eq(new TaskService.Options(Profile.FAST, null)));
    }

    @Test
    void outputFormatIsNormalisedAndValidated() throws Exception {
        mvc.perform(upload("ROLE_USER", "outputFormat", "JPG")).andExpect(status().isAccepted());
        verify(taskService).createTask(any(), any(), eq(2), eq("alice"),
                eq(new TaskService.Options(null, null, null, "jpeg")));
        mvc.perform(upload("ROLE_USER", "outputFormat", "png", "modelId", "lanczos-x2")).andExpect(status().isAccepted());
        verify(taskService).createTask(any(), any(), eq(2), eq("alice"),
                eq(new TaskService.Options(null, null, "lanczos-x2", null)));
        mvc.perform(upload("ROLE_USER", "outputFormat", "webp")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("WebP")));
        mvc.perform(upload("ROLE_USER", "outputFormat", "tiff")).andExpect(status().isBadRequest());
    }

    @Test
    void invalidProfileIs400() throws Exception {
        mvc.perform(upload("ROLE_USER", "profile", "ultra")).andExpect(status().isBadRequest());
        verify(taskService, never()).createTask(any(), any(), any(), any(), any());
    }

    @Test
    void strategyOverrideRequiresAdmin() throws Exception {
        mvc.perform(upload("ROLE_USER", "strategy", "static")).andExpect(status().isForbidden());
        mvc.perform(upload("ROLE_ADMIN ROLE_USER", "strategy", "static")).andExpect(status().isAccepted());
        verify(taskService).createTask(any(), any(), eq(2), eq("alice"),
                eq(new TaskService.Options(null, "static")));
    }

    @Test
    void unknownStrategyIs400ForAdmin() throws Exception {
        mvc.perform(upload("ROLE_ADMIN", "strategy", "magic")).andExpect(status().isBadRequest());
    }

    @Test
    void strategyOverrideCanBeDisabled() throws Exception {
        routingProperties.setAllowStrategyOverride(false);
        mvc.perform(upload("ROLE_ADMIN", "strategy", "static")).andExpect(status().isForbidden());
    }

    @Test
    void getTaskReturnsRoutingDecision() throws Exception {
        UUID id = UUID.randomUUID();
        TaskEntity e = TaskEntity.builder().id(id).status(TaskStatus.PENDING).scaleFactor(2).routedPool("heavy")
                .modelId("quality-x2").routingStrategy("load-aware").routingReason("detailed photo").build();
        when(taskService.getTask(id, "alice")).thenReturn(new TaskResponse(e, 1234L));

        mvc.perform(get("/api/v1/tasks/" + id).with(jwt().jwt(j -> j.subject("alice"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.routedPool").value("heavy"))
                .andExpect(jsonPath("$.modelId").value("quality-x2"))
                .andExpect(jsonPath("$.routingReason").value("detailed photo"))
                .andExpect(jsonPath("$.etaMs").value(1234))
                .andExpect(jsonPath("$.quality").doesNotExist());
    }

    @Test
    void foreignOrMissingTaskMapsToStatus() throws Exception {
        UUID id = UUID.randomUUID();
        when(taskService.getTask(id, "alice")).thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN));
        mvc.perform(get("/api/v1/tasks/" + id).with(jwt().jwt(j -> j.subject("alice"))))
                .andExpect(status().isForbidden());
        when(taskService.getTask(id, "bob")).thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND));
        mvc.perform(get("/api/v1/tasks/" + id).with(jwt().jwt(j -> j.subject("bob"))))
                .andExpect(status().isNotFound());
    }

    @Test
    void listAndDownload() throws Exception {
        UUID id = UUID.randomUUID();
        when(taskService.listTasks("alice", null, 0, 20)).thenReturn(new com.upscaller.task_service.dto.TaskPage(List.of(), 0, 20, 0, 0));
        mvc.perform(get("/api/v1/tasks").with(jwt().jwt(j -> j.subject("alice"))))
                .andExpect(status().isOk()).andExpect(content().json("{\"items\":[],\"page\":0,\"size\":20,\"totalElements\":0,\"totalPages\":0}"));
        when(taskService.downloadResult(id, "alice")).thenReturn(
                new TaskService.StoredFile(new ByteArrayInputStream(new byte[]{1, 2}), 2, "image/png", "cat_x2.png"));
        mvc.perform(get("/api/v1/tasks/" + id + "/download").with(jwt().jwt(j -> j.subject("alice"))))
                .andExpect(status().isOk()).andExpect(content().contentType("image/png"))
                .andExpect(header().longValue("Content-Length", 2))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("cat_x2.png")));
    }

    @Test
    void contentDispositionKeepsAsciiNamesPlainAndEncodesTheRest() {
        assertEquals("attachment; filename=\"cat_x2.png\"", TaskController.contentDisposition("cat_x2.png"));
        assertEquals("attachment; filename=\"my photo_x2.png\"", TaskController.contentDisposition("my photo_x2.png"));
        String h = TaskController.contentDisposition("zażółć\"q\"_x2.png");
        assertEquals("attachment; filename=\"za_____q__x2.png\"; filename*=UTF-8''za%C5%BC%C3%B3%C5%82%C4%87%22q%22_x2.png", h);
    }

    @Test
    void listPassesPagingAndStatusFilterAndRejectsBadValues() throws Exception {
        when(taskService.listTasks("alice", com.upscaller.task_service.domain.TaskStatus.FAILED, 2, 5))
                .thenReturn(new com.upscaller.task_service.dto.TaskPage(List.of(), 2, 5, 11, 3));
        mvc.perform(get("/api/v1/tasks").param("page", "2").param("size", "5").param("status", "failed")
                        .with(jwt().jwt(j -> j.subject("alice"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalPages").value(3));
        mvc.perform(get("/api/v1/tasks").param("status", "nope").with(jwt().jwt(j -> j.subject("alice"))))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/tasks").param("page", "x").with(jwt().jwt(j -> j.subject("alice"))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void retryDeleteOriginalAndSystemStatus() throws Exception {
        UUID id = UUID.randomUUID();
        when(taskService.retry(eq(id), eq("alice"), eq(new TaskService.Options(Profile.FAST, null))))
                .thenReturn(new TaskCreateResponse(UUID.randomUUID(), "PENDING", "ok"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/tasks/" + id + "/retry")
                        .param("profile", "fast").with(jwt().jwt(j -> j.subject("alice"))))
                .andExpect(status().isAccepted());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/tasks/" + id + "/retry")
                        .param("profile", "bogus").with(jwt().jwt(j -> j.subject("alice"))))
                .andExpect(status().isBadRequest());

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/v1/tasks/" + id)
                        .with(jwt().jwt(j -> j.subject("alice")))).andExpect(status().isNoContent());
        verify(taskService).delete(id, "alice");

        when(taskService.originalContentType(id, "alice")).thenReturn("image/jpeg");
        when(taskService.downloadOriginal(id, "alice")).thenReturn(new ByteArrayInputStream(new byte[]{1}));
        mvc.perform(get("/api/v1/tasks/" + id + "/original").with(jwt().jwt(j -> j.subject("alice"))))
                .andExpect(status().isOk()).andExpect(content().contentType("image/jpeg"));
    }

    @Test
    void unauthenticatedIs401() throws Exception {
        mvc.perform(get("/api/v1/tasks")).andExpect(status().isUnauthorized());
    }
}
