package com.upscaller.task_service.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.upscaller.task_service.analysis.ImageAnalyzer;
import com.upscaller.task_service.analysis.ImageFeatures;
import com.upscaller.task_service.domain.TaskEntity;
import com.upscaller.task_service.domain.TaskStatus;
import com.upscaller.task_service.dto.TaskCreateResponse;
import com.upscaller.task_service.dto.TaskMessage;
import com.upscaller.task_service.dto.TaskResponse;
import com.upscaller.task_service.repository.TaskRepository;
import com.upscaller.task_service.routing.Profile;
import com.upscaller.task_service.routing.RoutingDecision;
import com.upscaller.task_service.routing.RoutingService;
import com.upscaller.task_service.routing.SystemStateService;
import com.upscaller.task_service.validation.UploadValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import com.upscaller.task_service.error.ApiException;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TaskServiceTest {

    StorageService storage = mock(StorageService.class);
    TaskRepository repo = mock(TaskRepository.class);
    MessagePublisherService publisher = mock(MessagePublisherService.class);
    ImageAnalyzer analyzer = mock(ImageAnalyzer.class);
    RoutingService routing = mock(RoutingService.class);
    SystemStateService state = mock(SystemStateService.class);
    TaskService service;

    final MockMultipartFile file = new MockMultipartFile("file", "a.png", "image/png", new byte[]{1, 2, 3});
    final ImageFeatures features = new ImageFeatures(1000, 500, 0.5, 2, 3, 0, "png", false,
            0.1, 1, 7, 0.3, 100, 0.1, 1, 0);
    final RoutingDecision decision = new RoutingDecision("heavy", "quality-x2", Profile.QUALITY, "detailed photo", 7500, "load-aware");

    @BeforeEach
    void setUp() {
        service = new TaskService(storage, repo, publisher, analyzer, routing, state, new ObjectMapper());
    }

    @Test
    void createTaskRoutesPersistsAndPublishesToDecidedPool() throws Exception {
        UUID id = UUID.randomUUID();
        when(analyzer.analyze(any(), eq("png"))).thenReturn(features);
        when(routing.route(features, 2, Profile.QUALITY, "static")).thenReturn(decision);
        when(storage.upload(any(), any(), eq("alice"))).thenReturn("users/alice/k.png");
        when(repo.save(any())).thenAnswer(i -> {
            TaskEntity t = i.getArgument(0);
            t.setId(id);
            return t;
        });

        TaskCreateResponse r = service.createTask(file, UploadValidator.ImageType.PNG, 2, "alice",
                new TaskService.Options(Profile.QUALITY, "static"));

        assertEquals(id, r.getTaskId());
        assertEquals("PENDING", r.getStatus());
        ArgumentCaptor<TaskEntity> saved = ArgumentCaptor.forClass(TaskEntity.class);
        verify(repo).save(saved.capture());
        TaskEntity t = saved.getValue();
        assertEquals("heavy", t.getRoutedPool());
        assertEquals("quality-x2", t.getModelId());
        assertEquals("load-aware", t.getRoutingStrategy());
        assertEquals("detailed photo", t.getRoutingReason());
        assertEquals(7500L, t.getEstimatedCostMs());
        assertSame(features, t.getFeatures());
        assertEquals("alice", t.getUserId());

        ArgumentCaptor<TaskMessage> msg = ArgumentCaptor.forClass(TaskMessage.class);
        verify(publisher).publishTask(msg.capture(), eq("heavy"), eq(7)); // 0.5 MP -> priority 7
        assertNull(msg.getValue().getOutputFormat());
        assertEquals("quality-x2", msg.getValue().getModelId());
        assertEquals("QUALITY", msg.getValue().getProfile());
        assertEquals(2, msg.getValue().getScaleFactor());
        assertEquals(1000, msg.getValue().getFeatures().get("width"));
    }

    @Test
    void explicitModelBypassesStrategyRouting() throws Exception {
        UUID id = UUID.randomUUID();
        RoutingDecision explicit = new RoutingDecision("fast", "lanczos-x2", Profile.FAST,
                "user selected Lanczos-3 (lanczos-x2)", 10, "user-selected");
        when(analyzer.analyze(any(), eq("png"))).thenReturn(features);
        when(routing.routeExplicit("lanczos-x2", features, 2)).thenReturn(explicit);
        when(storage.upload(any(), any(), eq("alice"))).thenReturn("users/alice/k.png");
        when(repo.save(any())).thenAnswer(i -> {
            TaskEntity t = i.getArgument(0);
            t.setId(id);
            return t;
        });

        service.createTask(file, UploadValidator.ImageType.PNG, 2, "alice", new TaskService.Options(null, null, "lanczos-x2"));

        verify(routing, never()).route(any(), anyInt(), any(), any());
        verify(repo).save(argThat(t -> "lanczos-x2".equals(t.getModelId()) && "fast".equals(t.getRoutedPool())
                && "user-selected".equals(t.getRoutingStrategy()) && t.getRequestedProfile() == null));
        verify(publisher).publishTask(argThat(m -> "lanczos-x2".equals(m.getModelId())), eq("fast"), anyInt());
    }

    @Test
    void invalidExplicitModelFailsBeforeAnythingIsStored() throws Exception {
        when(analyzer.analyze(any(), any())).thenReturn(features);
        when(routing.routeExplicit(eq("nope-x2"), any(), eq(2)))
                .thenThrow(new ApiException(HttpStatus.BAD_REQUEST, "Unknown model 'nope-x2'"));
        ApiException e = assertThrows(ApiException.class, () -> service.createTask(file, UploadValidator.ImageType.PNG, 2,
                "alice", new TaskService.Options(null, null, "nope-x2")));
        assertEquals(HttpStatus.BAD_REQUEST, e.getStatus());
        verifyNoInteractions(storage, publisher);
        verify(repo, never()).save(any());
    }

    @Test
    void createTaskWithoutFeaturesStillRoutes() throws Exception {
        when(analyzer.analyze(any(), any())).thenReturn(null);
        when(routing.route(isNull(), eq(4), isNull(), isNull())).thenReturn(decision);
        when(storage.upload(any(), any(), any())).thenReturn("k");
        when(repo.save(any())).thenAnswer(i -> {
            TaskEntity t = i.getArgument(0);
            t.setId(UUID.randomUUID());
            return t;
        });

        service.createTask(file, UploadValidator.ImageType.JPEG, 4, "bob", TaskService.Options.NONE);

        verify(analyzer).analyze(any(), eq("jpeg"));
        verify(publisher).publishTask(argThat(m -> m.getFeatures() == null), eq("heavy"), eq(5));
    }

    @Test
    void storageFailureBecomes503WithMessageAndNothingIsPublished() throws Exception {
        when(analyzer.analyze(any(), any())).thenReturn(features);
        when(routing.route(any(), anyInt(), any(), any())).thenReturn(decision);
        when(storage.upload(any(), any(), any())).thenThrow(new RuntimeException("minio"));

        ApiException e = assertThrows(ApiException.class,
                () -> service.createTask(file, UploadValidator.ImageType.PNG, 2, "alice", TaskService.Options.NONE));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, e.getStatus());
        assertFalse(e.getMessage().isBlank());
        verifyNoInteractions(publisher);
        verify(repo, never()).save(any());
    }

    @Test
    void databaseFailureDeletesTheUploadedObject() throws Exception {
        when(analyzer.analyze(any(), any())).thenReturn(features);
        when(routing.route(any(), anyInt(), any(), any())).thenReturn(decision);
        when(storage.upload(any(), any(), any())).thenReturn("users/alice/k.png");
        when(repo.save(any())).thenThrow(new RuntimeException("db down"));

        ApiException e = assertThrows(ApiException.class,
                () -> service.createTask(file, UploadValidator.ImageType.PNG, 2, "alice", TaskService.Options.NONE));
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, e.getStatus());
        verify(storage).delete("users/alice/k.png");
        verifyNoInteractions(publisher);
    }

    @Test
    void publishFailureMarksTaskFailedAndKeepsTheOriginal() throws Exception {
        UUID id = UUID.randomUUID();
        when(analyzer.analyze(any(), any())).thenReturn(features);
        when(routing.route(any(), anyInt(), any(), any())).thenReturn(decision);
        when(storage.upload(any(), any(), any())).thenReturn("users/alice/k.png");
        when(repo.save(any())).thenAnswer(i -> {
            TaskEntity t = i.getArgument(0);
            t.setId(id);
            return t;
        });
        doThrow(new RuntimeException("rabbit down")).when(publisher).publishTask(any(), any(), anyInt());

        ApiException e = assertThrows(ApiException.class,
                () -> service.createTask(file, UploadValidator.ImageType.PNG, 2, "alice", TaskService.Options.NONE));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, e.getStatus());
        assertTrue(e.getMessage().contains(id.toString()));
        verify(repo).updateTaskStatusIfActive(eq(id), eq(TaskStatus.FAILED), isNull(), contains("queued"));
        verify(storage, never()).delete(any()); // the task row still references it (retry/delete clean it up)
    }

    @Test
    void createTaskStoresSanitisedOriginalFilename() throws Exception {
        when(analyzer.analyze(any(), any())).thenReturn(features);
        when(routing.route(any(), anyInt(), any(), any())).thenReturn(decision);
        when(storage.upload(any(), any(), any())).thenReturn("k");
        when(repo.save(any())).thenAnswer(i -> {
            TaskEntity t = i.getArgument(0);
            t.setId(UUID.randomUUID());
            return t;
        });
        MockMultipartFile evil = new MockMultipartFile("file", "..\\..\\secret/my holiday\n.png", "image/png", new byte[]{1});
        service.createTask(evil, UploadValidator.ImageType.PNG, 2, "alice", TaskService.Options.NONE);
        verify(repo).save(argThat(t -> "my holiday.png".equals(t.getOriginalFilename())));
    }

    @Test
    void filenameSanitising() {
        assertNull(TaskService.sanitizeFilename(null));
        assertNull(TaskService.sanitizeFilename("  "));
        assertNull(TaskService.sanitizeFilename("a/.."));
        assertEquals("photo.jpg", TaskService.sanitizeFilename("C:\\x\\photo.jpg"));
        assertEquals(255, TaskService.sanitizeFilename("a".repeat(400)).length());
    }

    @Test
    void resultFilenameUsesOriginalNameAndScale() {
        TaskEntity t = task("alice", TaskStatus.COMPLETED);
        t.setOriginalFilename("holiday.photo.JPG");
        assertEquals("holiday.photo_x2.png", TaskService.resultFilename(t));
        t.setOriginalFilename(null);
        assertEquals("result_" + t.getId() + "_x2.png", TaskService.resultFilename(t));
        t.setOriginalFilename("holiday.png");
        t.setResultFileKey("results/" + t.getId() + ".jpg");
        assertEquals("holiday_x2.jpg", TaskService.resultFilename(t));
    }

    private TaskEntity task(String owner, TaskStatus status) {
        return TaskEntity.builder().id(UUID.randomUUID()).userId(owner).status(status).scaleFactor(2)
                .estimatedCostMs(5000L).routedPool("standard").modelId("compact-x2").build();
    }

    @Test
    void getTaskEnforcesOwnership() {
        TaskEntity t = task("alice", TaskStatus.COMPLETED);
        when(repo.findById(t.getId())).thenReturn(Optional.of(t));

        assertEquals(t.getId(), service.getTask(t.getId(), "alice").getId());
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class,
                () -> service.getTask(t.getId(), "mallory")).getStatus());
        UUID missing = UUID.randomUUID();
        when(repo.findById(missing)).thenReturn(Optional.empty());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ApiException.class,
                () -> service.getTask(missing, "alice")).getStatus());
    }

    @Test
    void etaOfPendingTaskIsQueueWaitPlusCost() {
        TaskEntity t = task("alice", TaskStatus.PENDING);
        when(repo.findById(t.getId())).thenReturn(Optional.of(t));
        when(state.estimatedWaitMs("standard", 5000)).thenReturn(20_000.0);

        TaskResponse r = service.getTask(t.getId(), "alice");
        assertEquals(25_000L, r.getEtaMs());
        assertEquals("compact-x2", r.getModelId());
        assertEquals("standard", r.getRoutedPool());
    }

    @Test
    void etaIsUnknownWhenPoolHasNoConsumers() {
        TaskEntity t = task("alice", TaskStatus.PENDING);
        when(repo.findById(t.getId())).thenReturn(Optional.of(t));
        when(state.estimatedWaitMs(any(), anyLong())).thenReturn(-1.0);
        assertNull(service.getTask(t.getId(), "alice").getEtaMs());
    }

    @Test
    void etaOfProcessingTaskIsRemainingCost() {
        TaskEntity t = task("alice", TaskStatus.PROCESSING);
        t.setUpdatedAt(Instant.now().minusMillis(2000));
        Long eta = service.eta(t);
        assertTrue(eta >= 2500 && eta <= 3100, "eta " + eta);
        t.setUpdatedAt(Instant.now().minusSeconds(60));
        assertEquals(0L, service.eta(t));
    }

    @Test
    void finalTasksHaveNoEta() {
        assertNull(service.eta(task("a", TaskStatus.COMPLETED)));
        assertNull(service.eta(task("a", TaskStatus.FAILED)));
        TaskEntity legacy = task("a", TaskStatus.PENDING);
        legacy.setRoutedPool(null);
        assertNull(service.eta(legacy));
    }

    @Test
    void listTasksPagesFiltersAndValidates() {
        var page = new org.springframework.data.domain.PageImpl<>(
                java.util.List.of(task("alice", TaskStatus.COMPLETED), task("alice", TaskStatus.FAILED)),
                org.springframework.data.domain.PageRequest.of(1, 2), 5);
        when(repo.findByUserId(eq("alice"), any())).thenReturn(page);
        var r = service.listTasks("alice", null, 1, 2);
        assertEquals(2, r.items().size());
        assertEquals(1, r.page());
        assertEquals(5, r.totalElements());
        assertEquals(3, r.totalPages());

        when(repo.findByUserIdAndStatus(eq("alice"), eq(TaskStatus.FAILED), any()))
                .thenReturn(new org.springframework.data.domain.PageImpl<>(java.util.List.of()));
        assertEquals(0, service.listTasks("alice", TaskStatus.FAILED, 0, 20).items().size());

        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class, () -> service.listTasks("alice", null, -1, 20)).getStatus());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class, () -> service.listTasks("alice", null, 0, 0)).getStatus());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class, () -> service.listTasks("alice", null, 0, 101)).getStatus());
    }

    @Test
    void downloadReturnsStreamSizeTypeAndFilename() throws Exception {
        TaskEntity t = task("alice", TaskStatus.COMPLETED);
        t.setResultFileKey("results/x.png");
        t.setOriginalFilename("cat.jpg");
        when(repo.findByIdAndUserId(t.getId(), "alice")).thenReturn(Optional.of(t));
        InputStream in = new ByteArrayInputStream(new byte[]{9});
        when(storage.stat("results/x.png")).thenReturn(new StorageService.ObjectInfo(1, "image/png"));
        when(storage.download("results/x.png")).thenReturn(in);
        TaskService.StoredFile f = service.downloadResult(t.getId(), "alice");
        assertSame(in, f.stream());
        assertEquals(1, f.size());
        assertEquals("image/png", f.contentType());
        assertEquals("cat_x2.png", f.filename());
    }

    @Test
    void downloadErrorsAre404Or409() throws Exception {
        TaskEntity t = task("alice", TaskStatus.COMPLETED);
        when(repo.findByIdAndUserId(t.getId(), "bob")).thenReturn(Optional.empty());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ApiException.class,
                () -> service.downloadResult(t.getId(), "bob")).getStatus());

        for (TaskStatus st : new TaskStatus[]{TaskStatus.PENDING, TaskStatus.PROCESSING, TaskStatus.FAILED}) {
            TaskEntity n = task("alice", st);
            when(repo.findByIdAndUserId(n.getId(), "alice")).thenReturn(Optional.of(n));
            ApiException e = assertThrows(ApiException.class, () -> service.downloadResult(n.getId(), "alice"));
            assertEquals(HttpStatus.CONFLICT, e.getStatus());
            assertTrue(e.getMessage().contains(st.name()));
        }

        TaskEntity noKey = task("alice", TaskStatus.COMPLETED);
        when(repo.findByIdAndUserId(noKey.getId(), "alice")).thenReturn(Optional.of(noKey));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class,
                () -> service.downloadResult(noKey.getId(), "alice")).getStatus());
    }

    @Test
    void downloadStorageProblemsAreMeaningful() throws Exception {
        TaskEntity t = task("alice", TaskStatus.COMPLETED);
        t.setResultFileKey("k");
        when(repo.findByIdAndUserId(t.getId(), "alice")).thenReturn(Optional.of(t));

        when(storage.stat("k")).thenThrow(new RuntimeException("minio down"));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, assertThrows(ApiException.class,
                () -> service.downloadResult(t.getId(), "alice")).getStatus());

        io.minio.messages.ErrorResponse er = new io.minio.messages.ErrorResponse(
                "NoSuchKey", "missing", "bucket", "k", "res", "req", "host");
        doThrow(new io.minio.errors.ErrorResponseException(er, null, null)).when(storage).stat("k");
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ApiException.class,
                () -> service.downloadResult(t.getId(), "alice")).getStatus());
    }
}
