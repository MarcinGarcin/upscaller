package com.upscaller.task_service.service;

import com.upscaller.task_service.domain.TaskEntity;
import com.upscaller.task_service.domain.TaskStatus;
import com.upscaller.task_service.dto.TaskResponse;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TaskEventServiceTest {

    TaskService tasks = mock(TaskService.class);
    TaskEventService events = new TaskEventService(tasks);
    UUID id = UUID.randomUUID();

    TaskResponse resp(TaskStatus s, long updated) {
        TaskEntity e = TaskEntity.builder().id(id).status(s).scaleFactor(2).updatedAt(Instant.ofEpochSecond(updated)).build();
        return new TaskResponse(e);
    }

    @Test
    void keepsSubscriptionOpenUntilTaskIsFinal() {
        when(tasks.getTask(id, "alice")).thenReturn(resp(TaskStatus.PENDING, 1));
        events.subscribe(id, "alice");
        assertEquals(1, events.subscriptions());

        when(tasks.getTask(id, "alice")).thenReturn(resp(TaskStatus.PROCESSING, 2));
        events.poll();
        assertEquals(1, events.subscriptions());

        when(tasks.getTask(id, "alice")).thenReturn(resp(TaskStatus.COMPLETED, 3));
        events.poll();
        assertEquals(0, events.subscriptions());
    }

    @Test
    void alreadyFinalTaskIsNotRegistered() {
        when(tasks.getTask(id, "alice")).thenReturn(resp(TaskStatus.FAILED, 1));
        events.subscribe(id, "alice");
        assertEquals(0, events.subscriptions());
    }

    @Test
    void ownershipIsEnforcedOnSubscribe() {
        when(tasks.getTask(id, "bob")).thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN));
        assertThrows(ResponseStatusException.class, () -> events.subscribe(id, "bob"));
        assertEquals(0, events.subscriptions());
    }

    @Test
    void deletedTaskEndsSubscription() {
        when(tasks.getTask(id, "alice")).thenReturn(resp(TaskStatus.PENDING, 1));
        events.subscribe(id, "alice");
        when(tasks.getTask(id, "alice")).thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND));
        events.poll();
        assertEquals(0, events.subscriptions());
    }
}
