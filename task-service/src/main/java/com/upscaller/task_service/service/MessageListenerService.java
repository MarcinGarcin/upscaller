package com.upscaller.task_service.service;

import com.upscaller.task_service.domain.TaskStatus;
import com.upscaller.task_service.dto.ResultMessage;
import com.upscaller.task_service.repository.TaskRepository;
import com.upscaller.task_service.routing.ModelCatalog;
import com.upscaller.task_service.routing.SystemStateService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
public class MessageListenerService {

    private final TaskRepository taskRepository;
    private final SystemStateService systemState;
    private final ModelCatalog modelCatalog;

    @Autowired
    public MessageListenerService(TaskRepository taskRepository, SystemStateService systemState, ModelCatalog modelCatalog) {
        this.taskRepository = taskRepository;
        this.systemState = systemState;
        this.modelCatalog = modelCatalog;
    }

    public MessageListenerService(TaskRepository taskRepository) {
        this(taskRepository, null, null);
    }

    @RabbitListener(queues = "${upscale.topology.results-queue:upscale.results.queue}")
    @Transactional
    public void processResult(ResultMessage resultMessage) {
        TaskStatus status = TaskStatus.valueOf(resultMessage.getStatus());
        int updated = taskRepository.updateTaskStatusIfActive(
                resultMessage.getTaskId(),
                status,
                resultMessage.getResultFileKey(),
                resultMessage.getErrorMessage());

        if (updated > 0 && status == TaskStatus.COMPLETED
                && (resultMessage.getModelId() != null || resultMessage.getQuality() != null
                        || resultMessage.getResultSizeBytes() != null
                        || resultMessage.getProcessingMs() != null)) {
            taskRepository.findById(resultMessage.getTaskId()).ifPresent(t -> {
                t.setProcessedModelId(resultMessage.getModelId());
                t.setProcessingMs(resultMessage.getProcessingMs());
                t.setQuality(resultMessage.getQuality());
                t.setResultSizeBytes(resultMessage.getResultSizeBytes());
                taskRepository.save(t);

                // Feedback loop: update running cost averages from real measured execution times
                if (resultMessage.getProcessingMs() != null && resultMessage.getProcessingMs() > 0) {
                    if (systemState != null && t.getRoutedPool() != null) {
                        systemState.recordCompleted(t.getRoutedPool(), resultMessage.getProcessingMs());
                    }
                    if (modelCatalog != null && t.getFeatures() != null && t.getFeatures().megapixels() > 0) {
                        String model = resultMessage.getModelId() != null ? resultMessage.getModelId() : t.getModelId();
                        modelCatalog.recordMeasured(model, t.getFeatures().megapixels(), resultMessage.getProcessingMs());
                    }
                }
            });
        }

        if (updated == 0) {
            // Task is already COMPLETED/FAILED, or does not exist. Late/duplicate message: ignore.
            log.info("Ignored status {} for task {} (already final or unknown)",
                    status, resultMessage.getTaskId());
        }
    }
}
