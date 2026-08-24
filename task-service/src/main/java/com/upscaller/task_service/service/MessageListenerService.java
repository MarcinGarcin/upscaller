package com.upscaller.task_service.service;

import com.upscaller.task_service.config.RabbitMQConfig;
import com.upscaller.task_service.domain.TaskStatus;
import com.upscaller.task_service.dto.ResultMessage;
import com.upscaller.task_service.repository.TaskRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class MessageListenerService {

    private final TaskRepository taskRepository;

    @RabbitListener(queues = RabbitMQConfig.RESULTS_QUEUE)
    public void processResult(ResultMessage resultMessage) {
        taskRepository.findById(resultMessage.getTaskId()).ifPresent(task -> {
            task.setStatus(TaskStatus.valueOf(resultMessage.getStatus()));
            task.setResultFileKey(resultMessage.getResultFileKey());
            task.setErrorMessage(resultMessage.getErrorMessage());
            taskRepository.save(task);
        });
    }
}