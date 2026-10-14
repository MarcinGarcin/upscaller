package com.upscaller.task_service.service;

import com.upscaller.task_service.config.TopologyProperties;
import com.upscaller.task_service.domain.TaskEntity;
import com.upscaller.task_service.domain.TaskStatus;
import com.upscaller.task_service.repository.TaskRepository;
import com.upscaller.task_service.routing.PoolState;
import com.upscaller.task_service.routing.RoutingProperties;
import com.upscaller.task_service.routing.SystemState;
import com.upscaller.task_service.routing.SystemStateService;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class SystemStatusServiceTest {

    @Test
    void aggregatesQueuesThroughputAndLatency() {
        SystemStateService state = mock(SystemStateService.class);
        when(state.current()).thenReturn(new SystemState(Map.of(
                "standard", new PoolState("standard", 6, 2, 1000),
                "heavy", new PoolState("heavy", 3, 0, 5000))));
        TaskRepository repo = mock(TaskRepository.class);
        when(repo.countByStatus(any())).thenReturn(1L);
        when(repo.countByStatus(TaskStatus.PENDING)).thenReturn(9L);
        Instant now = Instant.now();
        TaskEntity quick = TaskEntity.builder().createdAt(now.minusSeconds(30)).updatedAt(now.minusSeconds(28)).build();
        TaskEntity old = TaskEntity.builder().createdAt(now.minusSeconds(400)).updatedAt(now.minusSeconds(396)).build();
        when(repo.findByStatusAndUpdatedAtAfter(eq(TaskStatus.COMPLETED), any())).thenReturn(List.of(quick, old));

        var s = new SystemStatusService(state, repo, new TopologyProperties(), new RoutingProperties()).status();

        assertEquals(3, s.pools().size());
        var std = s.pools().stream().filter(p -> p.pool().equals("standard")).findFirst().orElseThrow();
        assertEquals(6, std.queueDepth());
        assertEquals(2, std.workers());
        assertEquals(3000.0, std.estimatedWaitMs());
        var heavy = s.pools().stream().filter(p -> p.pool().equals("heavy")).findFirst().orElseThrow();
        assertNull(heavy.estimatedWaitMs(), "backlog without workers -> unbounded");
        var fast = s.pools().stream().filter(p -> p.pool().equals("fast")).findFirst().orElseThrow();
        assertEquals(0, fast.workers());
        assertEquals(9L, s.tasksByStatus().get("PENDING"));
        assertEquals(1, s.completedLastMinute());
        assertEquals(0.2, s.tasksPerMinute(), 1e-9); // only `quick` is within the last 5 min
        assertEquals(3000.0, s.avgLatencyMs(), 1e-9);
        assertEquals("load-aware", s.strategy());
    }

    @Test
    void emptyHistoryHasNoLatency() {
        SystemStateService state = mock(SystemStateService.class);
        when(state.current()).thenReturn(SystemState.empty());
        TaskRepository repo = mock(TaskRepository.class);
        when(repo.findByStatusAndUpdatedAtAfter(any(), any())).thenReturn(List.of());
        var s = new SystemStatusService(state, repo, new TopologyProperties(), new RoutingProperties()).status();
        assertNull(s.avgLatencyMs());
        assertEquals(0, s.tasksPerMinute());
    }
}
