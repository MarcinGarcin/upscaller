package com.upscaller.task_service.service;

import com.upscaller.task_service.domain.TaskEntity;
import com.upscaller.task_service.domain.TaskStatus;
import com.upscaller.task_service.repository.TaskRepository;
import com.upscaller.task_service.routing.PoolState;
import com.upscaller.task_service.routing.RoutingProperties;
import com.upscaller.task_service.routing.SystemStateService;
import com.upscaller.task_service.config.TopologyProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Data for the client's system dashboard (T-123): queues, workers, throughput and latency. */
@Service
@RequiredArgsConstructor
public class SystemStatusService {

    public record Pool(String pool, String queue, long queueDepth, int workers, double avgCostMs, Double estimatedWaitMs) {
    }

    public record Status(Instant at, String strategy, List<Pool> pools, Map<String, Long> tasksByStatus,
                         long completedLastMinute, double tasksPerMinute, Double avgLatencyMs) {
    }

    private final SystemStateService systemState;
    private final TaskRepository repo;
    private final TopologyProperties topology;
    private final RoutingProperties routing;

    public Status status() {
        Instant now = Instant.now();
        var state = systemState.current();
        List<Pool> pools = topology.getQueues().entrySet().stream().map(e -> {
            PoolState ps = state.pool(e.getKey());
            if (ps == null) {
                return new Pool(e.getKey(), e.getValue(), 0, 0, 0, null);
            }
            double wait = ps.waitMs(ps.avgCostMs());
            return new Pool(e.getKey(), e.getValue(), ps.queueDepth(), ps.consumers(), ps.avgCostMs(),
                    Double.isInfinite(wait) ? null : wait);
        }).toList();

        Map<String, Long> byStatus = new LinkedHashMap<>();
        for (TaskStatus s : TaskStatus.values()) {
            byStatus.put(s.name(), repo.countByStatus(s));
        }
        List<TaskEntity> recent = repo.findByStatusAndUpdatedAtAfter(TaskStatus.COMPLETED, now.minus(Duration.ofMinutes(15)));
        long lastMinute = recent.stream().filter(t -> t.getUpdatedAt().isAfter(now.minusSeconds(60))).count();
        long last5 = recent.stream().filter(t -> t.getUpdatedAt().isAfter(now.minus(Duration.ofMinutes(5)))).count();
        Double avg = recent.isEmpty() ? null : recent.stream()
                .mapToLong(t -> Duration.between(t.getCreatedAt(), t.getUpdatedAt()).toMillis()).average().orElse(0);
        return new Status(now, routing.getStrategy(), pools, byStatus, lastMinute, last5 / 5.0, avg);
    }
}
