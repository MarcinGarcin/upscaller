package com.upscaller.inference_worker.messaging;

import com.upscaller.inference_worker.dto.TaskMessage;
import com.upscaller.inference_worker.error.PermanentProcessingException;
import com.upscaller.inference_worker.service.UpscaleService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class TaskListener {

    private final UpscaleService upscaleService;
    private final ResultPublisher publisher;

    // Concurrency 1 / prefetch 1 are set in application.yaml: one task per worker node.
    // Queues depend on the worker pool (worker.pool), see RabbitConfig#workerQueueNames.
    // TransientProcessingException is NOT caught here on purpose: it propagates so that
    // Spring AMQP retries the message (and the MessageRecoverer reports FAILED at the end).
    @RabbitListener(queues = "#{@workerQueueNames}")
    public void onTask(TaskMessage task) {
        log.info("Received task {} (scale x{}, model={}, profile={})", task.getTaskId(), task.getScaleFactor(),
                task.getModelId(), task.getProfile());
        publisher.publishProcessing(task.getTaskId());
        try {
            UpscaleService.Result r = upscaleService.process(task);
            publisher.publishCompleted(task.getTaskId(), r.resultKey(), r.modelId(), r.processingMs(), r.quality(),
                    r.sizeBytes());
            log.info("Task {} completed with {} in {} ms -> {}", task.getTaskId(), r.modelId(),
                    r.processingMs(), r.resultKey());
        } catch (PermanentProcessingException e) {
            log.warn("Task {} failed permanently: {}", task.getTaskId(), e.getMessage());
            publisher.publishFailed(task.getTaskId(), e.getMessage());
        }
    }
}
