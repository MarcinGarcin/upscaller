package com.upscaller.task_service.routing;

import com.upscaller.task_service.config.TopologyProperties;
import com.upscaller.task_service.domain.TaskStatus;
import com.upscaller.task_service.repository.TaskRepository;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Collects queue depth, in-flight work and consumer count per pool via the AMQP admin API and database,
 * cached for {@code routing.load-aware.cache-ttl-ms}. Also keeps a running average cost per pool
 * (EWMA of measured processing times of tasks) used for wait estimation (TH-04).
 * Exposes upscale_pool_estimated_wait_seconds for KEDA autoscaling (TH-02).
 */
@Slf4j
@Service
public class SystemStateService {

    private static final double EWMA_ALPHA = 0.2;

    private final AmqpAdmin admin;
    private final TopologyProperties topology;
    private final long ttlMs;
    private final TaskRepository taskRepository;
    private final MeterRegistry meterRegistry;
    private final Map<String, Double> avgCost = new ConcurrentHashMap<>();
    private volatile SystemState cached = SystemState.empty();
    private volatile long cachedAt = 0;

    @Autowired
    public SystemStateService(AmqpAdmin admin, TopologyProperties topology, RoutingProperties props,
                              @Autowired(required = false) TaskRepository taskRepository,
                              @Autowired(required = false) MeterRegistry meterRegistry) {
        this.admin = admin;
        this.topology = topology;
        this.ttlMs = props.getLoadAware().getCacheTtlMs();
        this.taskRepository = taskRepository;
        this.meterRegistry = meterRegistry;

        if (meterRegistry != null && topology.getQueues() != null) {
            for (String pool : topology.getQueues().keySet()) {
                Gauge.builder("upscale.pool.estimated.wait.seconds", () -> {
                    double ms = estimatedWaitMs(pool, 0);
                    return ms > 0 ? ms / 1000.0 : 0.0;
                }).tags("pool", pool)
                .description("Estimated backlog wait time in seconds for KEDA autoscaler")
                .register(meterRegistry);
            }
        }
    }

    public SystemStateService(AmqpAdmin admin, TopologyProperties topology, RoutingProperties props) {
        this(admin, topology, props, null, null);
    }

    public SystemState current() {
        long now = System.currentTimeMillis();
        if (now - cachedAt < ttlMs) {
            return cached;
        }
        synchronized (this) {
            if (now - cachedAt < ttlMs) {
                return cached;
            }
            cached = collect();
            cachedAt = System.currentTimeMillis();
            return cached;
        }
    }

    private SystemState collect() {
        Map<String, PoolState> pools = new LinkedHashMap<>();
        for (var e : topology.getQueues().entrySet()) {
            try {
                Properties p = admin.getQueueProperties(e.getValue());
                if (p == null) {
                    continue;
                }
                long depth = ((Number) p.getOrDefault(RabbitAdmin.QUEUE_MESSAGE_COUNT, 0)).longValue();
                int consumers = ((Number) p.getOrDefault(RabbitAdmin.QUEUE_CONSUMER_COUNT, 0)).intValue();
                long inFlight = 0;
                if (taskRepository != null) {
                    try {
                        inFlight = taskRepository.countByStatusAndRoutedPool(TaskStatus.PROCESSING, e.getKey());
                    } catch (Exception ex) {
                        log.debug("Could not count in-flight tasks for pool {}: {}", e.getKey(), ex.getMessage());
                    }
                }
                pools.put(e.getKey(), new PoolState(e.getKey(), depth, inFlight, consumers, avgCost.getOrDefault(e.getKey(), 0.0)));
            } catch (AmqpException ex) {
                log.debug("Cannot read queue {}: {}", e.getValue(), ex.toString());
                return SystemState.empty(); // broker unreachable: no information rather than stale numbers
            }
        }
        return new SystemState(pools);
    }

    /** Called for every routed task to maintain the per-pool average cost. */
    public void recordRouted(String pool, long costMs) {
        if (pool != null && costMs > 0) {
            avgCost.merge(pool, (double) costMs, (old, v) -> old * (1 - EWMA_ALPHA) + v * EWMA_ALPHA);
        }
    }

    /** Called when a task finishes execution with the real measured processingMs (closes feedback loop, TH-04). */
    public void recordCompleted(String pool, long processingMs) {
        if (pool != null && processingMs > 0) {
            avgCost.merge(pool, (double) processingMs, (old, v) -> old * (1 - EWMA_ALPHA) + v * EWMA_ALPHA);
        }
    }

    /** Estimated queueing delay for a new task of the given pool (0 if unknown). */
    public double estimatedWaitMs(String pool, long fallbackCostMs) {
        PoolState ps = current().pool(pool);
        if (ps == null) {
            return 0;
        }
        double w = ps.waitMs(fallbackCostMs);
        return Double.isInfinite(w) ? -1 : w;
    }
}
