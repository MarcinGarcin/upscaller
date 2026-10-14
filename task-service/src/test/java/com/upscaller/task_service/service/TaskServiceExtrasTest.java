package com.upscaller.task_service.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.upscaller.task_service.analysis.ImageAnalyzer;
import com.upscaller.task_service.domain.TaskEntity;
import com.upscaller.task_service.domain.TaskStatus;
import com.upscaller.task_service.repository.TaskRepository;
import com.upscaller.task_service.routing.Profile;
import com.upscaller.task_service.routing.RoutingDecision;
import com.upscaller.task_service.routing.RoutingService;
import com.upscaller.task_service.routing.SystemStateService;
import com.upscaller.task_service.validation.UploadValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import com.upscaller.task_service.error.ApiException;

import java.io.ByteArrayInputStream;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Retry, delete and original download (T-121/T-122). */
class TaskServiceExtrasTest {

    StorageService storage = mock(StorageService.class);
    TaskRepository repo = mock(TaskRepository.class);
    MessagePublisherService publisher = mock(MessagePublisherService.class);
    ImageAnalyzer analyzer = mock(ImageAnalyzer.class);
    RoutingService routing = mock(RoutingService.class);
    TaskService service;

    @BeforeEach
    void setUp() {
        service = new TaskService(storage, repo, publisher, analyzer, routing, mock(SystemStateService.class), new ObjectMapper());
    }

    TaskEntity task(TaskStatus s, String key) {
        return TaskEntity.builder().id(UUID.randomUUID()).userId("alice").status(s).scaleFactor(2)
                .originalFileKey(key).resultFileKey("results/r.png").build();
    }

    @Test
    void retryCreatesNewTaskFromStoredOriginalWithNewProfile() throws Exception {
        TaskEntity old = task(TaskStatus.COMPLETED, "users/alice/a.jpg");
        when(repo.findById(old.getId())).thenReturn(Optional.of(old));
        when(storage.download("users/alice/a.jpg")).thenReturn(new ByteArrayInputStream(new byte[]{1, 2}));
        when(analyzer.analyze(any(), eq("jpeg"))).thenReturn(null);
        when(routing.route(isNull(), eq(2), eq(Profile.QUALITY), isNull()))
                .thenReturn(new RoutingDecision("heavy", "quality-x2", Profile.QUALITY, "user requested profile QUALITY", 10, "load-aware"));
        when(storage.uploadBytes(any(), eq(UploadValidator.ImageType.JPEG), eq("alice"))).thenReturn("users/alice/new.jpg");
        when(repo.save(any())).thenAnswer(i -> {
            TaskEntity t = i.getArgument(0);
            t.setId(UUID.randomUUID());
            return t;
        });

        var r = service.retry(old.getId(), "alice", new TaskService.Options(Profile.QUALITY, null));

        assertNotEquals(old.getId(), r.getTaskId());
        verify(repo).save(argThat(t -> "users/alice/new.jpg".equals(t.getOriginalFileKey())
                && "QUALITY".equals(t.getRequestedProfile()) && "heavy".equals(t.getRoutedPool())));
        verify(publisher).publishTask(any(), eq("heavy"), anyInt());
    }

    @Test
    void retryRejectsActiveForeignAndMissingTasks() {
        TaskEntity active = task(TaskStatus.PROCESSING, "k.png");
        when(repo.findById(active.getId())).thenReturn(Optional.of(active));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class,
                () -> service.retry(active.getId(), "alice", TaskService.Options.NONE)).getStatus());
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class,
                () -> service.retry(active.getId(), "bob", TaskService.Options.NONE)).getStatus());
        UUID none = UUID.randomUUID();
        when(repo.findById(none)).thenReturn(Optional.empty());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ApiException.class,
                () -> service.retry(none, "alice", TaskService.Options.NONE)).getStatus());
    }

    @Test
    void deleteRemovesObjectsAndRow() throws Exception {
        TaskEntity t = task(TaskStatus.COMPLETED, "k.png");
        when(repo.findById(t.getId())).thenReturn(Optional.of(t));
        service.delete(t.getId(), "alice");
        verify(storage).delete("k.png");
        verify(storage).delete("results/r.png");
        verify(repo).delete(t);
    }

    @Test
    void deleteStillRemovesRowWhenStorageFails() throws Exception {
        TaskEntity t = task(TaskStatus.FAILED, "k.png");
        when(repo.findById(t.getId())).thenReturn(Optional.of(t));
        doThrow(new RuntimeException("minio")).when(storage).delete(any());
        service.delete(t.getId(), "alice");
        verify(repo).delete(t);
    }

    @Test
    void activeTasksCannotBeDeleted() {
        TaskEntity t = task(TaskStatus.PENDING, "k.png");
        when(repo.findById(t.getId())).thenReturn(Optional.of(t));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class,
                () -> service.delete(t.getId(), "alice")).getStatus());
        verify(repo, never()).delete(any());
    }

    @Test
    void originalDownloadAndContentType() throws Exception {
        TaskEntity t = task(TaskStatus.COMPLETED, "users/a/x.webp");
        when(repo.findById(t.getId())).thenReturn(Optional.of(t));
        when(storage.download("users/a/x.webp")).thenReturn(new ByteArrayInputStream(new byte[]{7}));
        assertEquals("image/webp", service.originalContentType(t.getId(), "alice"));
        assertEquals(7, service.downloadOriginal(t.getId(), "alice").read());
        assertThrows(ApiException.class, () -> service.downloadOriginal(t.getId(), "bob"));
        when(storage.download(any())).thenThrow(new RuntimeException());
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, assertThrows(ApiException.class,
                () -> service.downloadOriginal(t.getId(), "alice")).getStatus());
    }

    @Test
    void keyTypeDetection() {
        assertEquals(UploadValidator.ImageType.PNG, TaskService.typeOfKey("a.png"));
        assertEquals(UploadValidator.ImageType.JPEG, TaskService.typeOfKey("a.JPEG"));
        assertEquals(UploadValidator.ImageType.PNG, TaskService.typeOfKey(null));
    }
}
