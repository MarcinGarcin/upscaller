package com.upscaller.inference_worker.messaging;

import com.upscaller.inference_worker.dto.TaskMessage;
import com.upscaller.inference_worker.error.PermanentProcessingException;
import com.upscaller.inference_worker.service.UpscaleService;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

@Slf4j
@Component
public class TaskListener {

    private final UpscaleService upscaleService;
    private final ResultPublisher publisher;
    private final MeterRegistry meterRegistry;
    private final String workerId;
    private final AtomicInteger busyGauge = new AtomicInteger(0);

    @Autowired
    public TaskListener(UpscaleService upscaleService, ResultPublisher publisher,
                        @Autowired(required = false) MeterRegistry meterRegistry) {
        this.upscaleService = upscaleService;
        this.publisher = publisher;
        this.meterRegistry = meterRegistry;
        this.workerId = resolveWorkerId();
        if (meterRegistry != null) {
            Gauge.builder("upscale.worker.busy", busyGauge, AtomicInteger::get)
                    .description("Whether worker is currently processing a task (1) or idle (0)")
                    .register(meterRegistry);
        }
    }

    public TaskListener(UpscaleService upscaleService, ResultPublisher publisher) {
        this(upscaleService, publisher, null);
    }

    private static String resolveWorkerId() {
        String host = System.getenv("HOSTNAME");
        if (host != null && !host.isBlank()) {
            return host;
        }
        String id = System.getenv("WORKER_ID");
        if (id != null && !id.isBlank()) {
            return id;
        }
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            return "worker-" + UUID.randomUUID().toString().substring(0, 8);
        }
    }

    @RabbitListener(queues = "#{@workerQueueNames}")
    public void onTask(TaskMessage task) {
        log.info("Received task {} on worker {} (scale x{}, model={}, profile={})",
                task.getTaskId(), workerId, task.getScaleFactor(), task.getModelId(), task.getProfile());
        Instant startedAt = Instant.now();
        busyGauge.set(1);
        publisher.publishProcessing(task.getTaskId(), startedAt, workerId);
        try {
            UpscaleService.Result r = upscaleService.process(task);
            Instant completedAt = Instant.now();
            publisher.publishCompleted(task.getTaskId(), r.resultKey(), r.modelId(), r.processingMs(),
                    r.quality(), r.sizeBytes(), workerId, startedAt, completedAt);
            log.info("Task {} completed with {} in {} ms -> {}", task.getTaskId(), r.modelId(),
                    r.processingMs(), r.resultKey());
        } catch (PermanentProcessingException e) {
            log.warn("Task {} failed permanently: {}", task.getTaskId(), e.getMessage());
            publisher.publishFailed(task.getTaskId(), e.getMessage(), workerId, startedAt, Instant.now());
            if (meterRegistry != null) {
                String model = task.getModelId() != null ? task.getModelId() : "unknown";
                Counter.builder("upscale.tasks.total")
                        .tags("model", model, "status", "FAILED")
                        .register(meterRegistry)
                        .increment();
            }
        } finally {
            busyGauge.set(0);
        }
    }
}
