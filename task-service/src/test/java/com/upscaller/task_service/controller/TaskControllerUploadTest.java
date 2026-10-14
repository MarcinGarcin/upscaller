package com.upscaller.task_service.controller;

import com.upscaller.task_service.config.SecurityConfig;
import com.upscaller.task_service.dto.TaskCreateResponse;
import com.upscaller.task_service.error.GlobalExceptionHandler;
import com.upscaller.task_service.service.TaskService;
import com.upscaller.task_service.validation.UploadValidator;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(TaskController.class)
@Import({SecurityConfig.class, GlobalExceptionHandler.class, UploadValidator.class})
class TaskControllerUploadTest {

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0};
    private static final byte[] JPG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0};
    private static final byte[] WEBP = {'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P'};

    @Autowired
    MockMvc mvc;
    @MockBean
    TaskService taskService;
    @MockBean
    com.upscaller.task_service.service.TaskEventService eventService;
    @MockBean
    JwtDecoder jwtDecoder;
    @MockBean
    com.upscaller.task_service.routing.RoutingService routingService;
    @MockBean
    com.upscaller.task_service.routing.RoutingProperties routingProperties;

    private MockHttpServletRequestBuilder post(MockMultipartFile file, String scale) {
        return multipart("/api/v1/tasks").file(file).param("scaleFactor", scale)
                .with(jwt().jwt(j -> j.subject("alice")));
    }

    @Test
    void validPngIsAccepted() throws Exception {
        when(taskService.createTask(any(), any(), eq(2), eq("alice"), any()))
                .thenReturn(new TaskCreateResponse(UUID.randomUUID(), "PENDING", "ok"));
        mvc.perform(post(new MockMultipartFile("file", "a.png", "image/png", PNG), "2"))
                .andExpect(status().isAccepted());
    }

    @Test
    void validJpegAndWebpAreAccepted() throws Exception {
        when(taskService.createTask(any(), any(), eq(4), eq("alice"), any()))
                .thenReturn(new TaskCreateResponse(UUID.randomUUID(), "PENDING", "ok"));
        mvc.perform(post(new MockMultipartFile("file", "a.jpg", "image/jpeg", JPG), "4")).andExpect(status().isAccepted());
        mvc.perform(post(new MockMultipartFile("file", "a.webp", "image/webp", WEBP), "4")).andExpect(status().isAccepted());
    }

    @Test
    void emptyFileIs400() throws Exception {
        mvc.perform(post(new MockMultipartFile("file", "a.png", "image/png", new byte[0]), "2"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value("Uploaded file is empty"));
        verify(taskService, never()).createTask(any(), any(), any(), any(), any());
    }

    @Test
    void wrongDeclaredContentTypeIs415() throws Exception {
        mvc.perform(post(new MockMultipartFile("file", "a.gif", "image/gif", PNG), "2"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.error").value("Unsupported Media Type"));
    }

    @Test
    void wrongMagicBytesIs415() throws Exception {
        mvc.perform(post(new MockMultipartFile("file", "evil.png", "image/png", "<html>not an image</html>".getBytes()), "2"))
                .andExpect(status().isUnsupportedMediaType());
    }

    @Test
    void declaredTypeNotMatchingContentIs415() throws Exception {
        mvc.perform(post(new MockMultipartFile("file", "a.jpg", "image/jpeg", PNG), "2"))
                .andExpect(status().isUnsupportedMediaType());
    }

    @Test
    void tooLargeFileIs413() throws Exception {
        byte[] big = new byte[26 * 1024 * 1024];
        System.arraycopy(PNG, 0, big, 0, PNG.length);
        mvc.perform(post(new MockMultipartFile("file", "a.png", "image/png", big), "2"))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.status").value(413));
    }

    @Test
    void invalidScaleFactorIs400() throws Exception {
        for (String s : new String[]{"3", "0", "-2", "abc", "2.5"}) {
            mvc.perform(post(new MockMultipartFile("file", "a.png", "image/png", PNG), s))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.status").value(400));
        }
    }

    @Test
    void missingScaleFactorIs400() throws Exception {
        mvc.perform(multipart("/api/v1/tasks").file(new MockMultipartFile("file", "a.png", "image/png", PNG))
                        .with(jwt()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void missingFileIs400() throws Exception {
        mvc.perform(multipart("/api/v1/tasks").param("scaleFactor", "2").with(jwt()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void unauthenticatedIs401() throws Exception {
        mvc.perform(multipart("/api/v1/tasks").file(new MockMultipartFile("file", "a.png", "image/png", PNG))
                        .param("scaleFactor", "2"))
                .andExpect(status().isUnauthorized());
    }
}
