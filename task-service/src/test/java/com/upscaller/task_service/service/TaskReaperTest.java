package com.upscaller.task_service.service;

import com.upscaller.task_service.domain.TaskEntity;
import com.upscaller.task_service.domain.TaskStatus;
import com.upscaller.task_service.repository.TaskRepository;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TaskReaperTest {

    TaskRepository repo = mock(TaskRepository.class);
    TaskReaper reaper = new TaskReaper(repo, Duration.ofMinutes(30));

    @Test
    void failsStaleTasksUsingTheConfiguredTimeout() {
        Instant now = Instant.parse("2026-01-01T12:00:00Z");
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        when(repo.findByStatusInAndUpdatedAtBefore(eq(Set.of(TaskStatus.PENDING, TaskStatus.PROCESSING)), eq(now.minus(Duration.ofMinutes(30)))))
                .thenReturn(List.of(
                        TaskEntity.builder().id(a).status(TaskStatus.PENDING).build(),
                        TaskEntity.builder().id(b).status(TaskStatus.PROCESSING).build()));
        when(repo.updateTaskStatusIfActive(any(), eq(TaskStatus.FAILED), isNull(), contains("30 min"))).thenReturn(1);

        assertEquals(2, reaper.reap(now));
        verify(repo).updateTaskStatusIfActive(eq(a), eq(TaskStatus.FAILED), isNull(), anyString());
        verify(repo).updateTaskStatusIfActive(eq(b), eq(TaskStatus.FAILED), isNull(), anyString());
    }

    @Test
    void expensiveTasksGetExtraTimeProportionalToTheirEstimatedCost() {
        Instant now = Instant.parse("2026-01-01T12:00:00Z");
        UUID cheap = UUID.randomUUID(), heavy = UUID.randomUUID(), hopeless = UUID.randomUUID();
        Instant fortyMinAgo = now.minus(Duration.ofMinutes(40));
        when(repo.findByStatusInAndUpdatedAtBefore(any(), any())).thenReturn(List.of(
                TaskEntity.builder().id(cheap).status(TaskStatus.PROCESSING).estimatedCostMs(1000L).updatedAt(fortyMinAgo).build(),
                // 1 h estimated -> allowance 30 min + 3 h
                TaskEntity.builder().id(heavy).status(TaskStatus.PROCESSING).estimatedCostMs(3_600_000L).updatedAt(fortyMinAgo).build(),
                TaskEntity.builder().id(hopeless).status(TaskStatus.PENDING).updatedAt(fortyMinAgo).build()));
        when(repo.updateTaskStatusIfActive(any(), any(), any(), any())).thenReturn(1);

        assertEquals(2, reaper.reap(now));
        verify(repo).updateTaskStatusIfActive(eq(cheap), any(), any(), any());
        verify(repo).updateTaskStatusIfActive(eq(hopeless), any(), any(), any());
        verify(repo, never()).updateTaskStatusIfActive(eq(heavy), any(), any(), any());
    }

    @Test
    void aResultThatArrivedInTheMeantimeWins() {
        UUID a = UUID.randomUUID();
        when(repo.findByStatusInAndUpdatedAtBefore(any(), any()))
                .thenReturn(List.of(TaskEntity.builder().id(a).status(TaskStatus.PROCESSING).build()));
        when(repo.updateTaskStatusIfActive(eq(a), any(), any(), any())).thenReturn(0); // already COMPLETED
        assertEquals(0, reaper.reap(Instant.now()));
    }

    @Test
    void nothingToDo() {
        when(repo.findByStatusInAndUpdatedAtBefore(any(), any())).thenReturn(List.of());
        assertEquals(0, reaper.reap(Instant.now()));
        verify(repo, never()).updateTaskStatusIfActive(any(), any(), any(), any());
    }
}
