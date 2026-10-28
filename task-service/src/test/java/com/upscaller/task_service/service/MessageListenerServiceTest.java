package com.upscaller.task_service.service;

import com.upscaller.task_service.domain.TaskEntity;
import com.upscaller.task_service.domain.TaskStatus;
import com.upscaller.task_service.dto.QualityReport;
import com.upscaller.task_service.dto.ResultMessage;
import com.upscaller.task_service.repository.TaskRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class MessageListenerServiceTest {

    TaskRepository repo = mock(TaskRepository.class);
    MessageListenerService service = new MessageListenerService(repo);
    UUID id = UUID.randomUUID();

    @Test
    void completedStoresWorkerDetails() {
        QualityReport q = new QualityReport(30.0, 0.9, 35.0, 0.95);
        ResultMessage m = new ResultMessage(id, "COMPLETED", "results/x.png", null, "compact-x2", 1234L, q, 4096L);
        TaskEntity t = TaskEntity.builder().id(id).status(TaskStatus.COMPLETED).build();
        when(repo.updateTaskStatusIfActive(id, TaskStatus.COMPLETED, "results/x.png", null)).thenReturn(1);
        when(repo.findById(id)).thenReturn(Optional.of(t));

        service.processResult(m);

        assertEquals("compact-x2", t.getProcessedModelId());
        assertEquals(1234L, t.getProcessingMs());
        assertSame(q, t.getQuality());
        assertEquals(4096L, t.getResultSizeBytes());
        verify(repo).save(t);
    }

    @Test
    void processingAndFailedOnlyUpdateStatus() {
        when(repo.updateTaskStatusIfActive(any(), any(), any(), any())).thenReturn(1);
        service.processResult(new ResultMessage(id, "PROCESSING", null, null));
        service.processResult(new ResultMessage(id, "FAILED", null, "boom"));
        verify(repo).updateTaskStatusIfActive(id, TaskStatus.FAILED, null, "boom");
        verify(repo, never()).findById(any());
        verify(repo, never()).save(any());
    }

    @Test
    void failedWithLongErrorMessageIsTruncated() {
        when(repo.updateTaskStatusIfActive(any(), any(), any(), any())).thenReturn(1);
        String longError = "x".repeat(3000);
        service.processResult(new ResultMessage(id, "FAILED", null, longError));
        verify(repo).updateTaskStatusIfActive(id, TaskStatus.FAILED, null, "x".repeat(2048));
    }

    @Test
    void completedWithOnlyProcessingMsStoresIt() {
        ResultMessage m = new ResultMessage(id, "COMPLETED", "results/x.png", null, null, 500L, null, null);
        TaskEntity t = TaskEntity.builder().id(id).status(TaskStatus.COMPLETED).build();
        when(repo.updateTaskStatusIfActive(id, TaskStatus.COMPLETED, "results/x.png", null)).thenReturn(1);
        when(repo.findById(id)).thenReturn(Optional.of(t));

        service.processResult(m);

        assertEquals(500L, t.getProcessingMs());
        assertNull(t.getProcessedModelId());
        assertNull(t.getQuality());
        assertNull(t.getResultSizeBytes());
        verify(repo).save(t);
    }

    @Test
    void lateMessageForFinalTaskIsIgnored() {
        when(repo.updateTaskStatusIfActive(eq(id), any(), any(), any())).thenReturn(0);
        service.processResult(new ResultMessage(id, "COMPLETED", "k", null, "m", 1L, null, null));
        verify(repo, never()).save(any());
    }

    @Test
    void completedUpdatesRunningCostAverages() {
        var state = mock(com.upscaller.task_service.routing.SystemStateService.class);
        var catalog = mock(com.upscaller.task_service.routing.ModelCatalog.class);
        var s = new MessageListenerService(repo, state, catalog);

        var features = new com.upscaller.task_service.analysis.ImageFeatures(100, 100, 0.01, 1, 100, 1, "png", false,
                0, 0, 0, 0, 0, 0, 0, 0);
        TaskEntity t = TaskEntity.builder().id(id).status(TaskStatus.COMPLETED)
                .routedPool("standard").modelId("compact-x2").features(features).build();
        when(repo.updateTaskStatusIfActive(id, TaskStatus.COMPLETED, "results/x.png", null)).thenReturn(1);
        when(repo.findById(id)).thenReturn(Optional.of(t));

        ResultMessage m = new ResultMessage(id, "COMPLETED", "results/x.png", null, "compact-x2", 1500L, null, 2048L);
        s.processResult(m);

        verify(state).recordCompleted("standard", 1500L);
        verify(catalog).recordMeasured("compact-x2", 0.01, 1500L);
    }
}
