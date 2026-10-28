package com.upscaller.task_service.service;

import com.upscaller.task_service.domain.TaskStatus;
import com.upscaller.task_service.dto.ResultMessage;
import com.upscaller.task_service.repository.TaskRepository;
import com.upscaller.task_service.routing.ModelCatalog;
import com.upscaller.task_service.routing.SystemStateService;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;

/**
 * Consumes result messages from workers, updates tasks in the database,
 * closes the adaptive routing feedback loop, and publishes custom observability metrics (TH-04, TH-06).
 */
@Slf4j
@Service
public class MessageListenerService {

    private final TaskRepository taskRepository;
    private final SystemStateService systemState;
    private final ModelCatalog modelCatalog;
    private final MeterRegistry meterRegistry;

    @Autowired
    public MessageListenerService(TaskRepository taskRepository, SystemStateService systemState,
                                  ModelCatalog modelCatalog, @Autowired(required = false) MeterRegistry meterRegistry) {
        this.taskRepository = taskRepository;
        this.systemState = systemState;
        this.modelCatalog = modelCatalog;
        this.meterRegistry = meterRegistry;
    }

    public MessageListenerService(TaskRepository taskRepository, SystemStateService systemState, ModelCatalog modelCatalog) {
        this(taskRepository, systemState, modelCatalog, null);
    }

    public MessageListenerService(TaskRepository taskRepository) {
        this(taskRepository, null, null, null);
    }

    private static final int MAX_ERROR_LENGTH = 2048;

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    @RabbitListener(queues = "${upscale.topology.results-queue:upscale.results.queue}")
    @Transactional
    public void processResult(ResultMessage resultMessage) {
        TaskStatus status = TaskStatus.valueOf(resultMessage.getStatus());
        int updated = taskRepository.updateTaskStatusIfActive(
                resultMessage.getTaskId(),
                status,
                resultMessage.getResultFileKey(),
                truncate(resultMessage.getErrorMessage(), MAX_ERROR_LENGTH));

        boolean hasExtraUpdates = status == TaskStatus.COMPLETED
                || resultMessage.getWorkerId() != null
                || resultMessage.getStartedAt() != null;
        if (updated > 0 && hasExtraUpdates) {
            taskRepository.findById(resultMessage.getTaskId()).ifPresent(t -> {
                if (resultMessage.getWorkerId() != null) {
                    t.setWorkerId(resultMessage.getWorkerId());
                }
                if (resultMessage.getStartedAt() != null && t.getStartedAt() == null) {
                    t.setStartedAt(resultMessage.getStartedAt());
                }
                if (status == TaskStatus.COMPLETED) {
                    Instant completedAt = resultMessage.getCompletedAt() != null ? resultMessage.getCompletedAt() : Instant.now();
                    t.setCompletedAt(completedAt);
                    if (resultMessage.getModelId() != null) t.setProcessedModelId(resultMessage.getModelId());
                    if (resultMessage.getProcessingMs() != null) t.setProcessingMs(resultMessage.getProcessingMs());
                    if (resultMessage.getQuality() != null) t.setQuality(resultMessage.getQuality());
                    if (resultMessage.getResultSizeBytes() != null) t.setResultSizeBytes(resultMessage.getResultSizeBytes());

                    // Feedback loop: update running cost averages from real measured execution times (TH-04)
                    if (resultMessage.getProcessingMs() != null && resultMessage.getProcessingMs() > 0) {
                        if (systemState != null && t.getRoutedPool() != null) {
                            systemState.recordCompleted(t.getRoutedPool(), resultMessage.getProcessingMs());
                        }
                        if (modelCatalog != null && t.getFeatures() != null && t.getFeatures().megapixels() > 0) {
                            String model = resultMessage.getModelId() != null ? resultMessage.getModelId() : t.getModelId();
                            modelCatalog.recordMeasured(model, t.getFeatures().megapixels(), resultMessage.getProcessingMs());
                        }
                    }

                    // Metrics (TH-06, TH-04)
                    if (meterRegistry != null) {
                        String strategy = t.getRoutingStrategy() != null ? t.getRoutingStrategy() : "unknown";
                        String pool = t.getRoutedPool() != null ? t.getRoutedPool() : "unknown";
                        if (t.getCreatedAt() != null) {
                            Timer.builder("upscale.task.e2e.seconds")
                                    .tags("strategy", strategy, "pool", pool)
                                    .publishPercentileHistogram()
                                    .register(meterRegistry)
                                    .record(Duration.between(t.getCreatedAt(), completedAt));

                            if (t.getStartedAt() != null) {
                                Timer.builder("upscale.task.queue.wait.seconds")
                                        .tags("pool", pool)
                                        .publishPercentileHistogram()
                                        .register(meterRegistry)
                                        .record(Duration.between(t.getCreatedAt(), t.getStartedAt()));
                            }
                        }

                        if (t.getEstimatedCostMs() != null && resultMessage.getProcessingMs() != null && resultMessage.getProcessingMs() > 0) {
                            double errorRatio = Math.abs(t.getEstimatedCostMs() - resultMessage.getProcessingMs())
                                    / (double) resultMessage.getProcessingMs();
                            DistributionSummary.builder("routing.estimate.error.ratio")
                                    .tags("pool", pool, "model", t.getModelId() != null ? t.getModelId() : "unknown")
                                    .register(meterRegistry)
                                    .record(errorRatio);
                        }
                    }
                } else if (status == TaskStatus.FAILED) {
                    t.setCompletedAt(resultMessage.getCompletedAt() != null ? resultMessage.getCompletedAt() : Instant.now());
                }
                taskRepository.save(t);
            });
        }

        if (updated == 0) {
            // Task is already COMPLETED/FAILED, or does not exist. Late/duplicate message: ignore.
            log.info("Ignored status {} for task {} (already final or unknown)",
                    status, resultMessage.getTaskId());
        }
    }
}
