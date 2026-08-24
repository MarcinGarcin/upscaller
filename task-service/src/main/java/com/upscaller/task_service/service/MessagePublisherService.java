package com.upscaller.task_service.service;

import com.upscaller.task_service.config.RabbitMQConfig;
import com.upscaller.task_service.dto.TaskMessage;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class MessagePublisherService {

    private final RabbitTemplate rabbitTemplate;

    public void publishTask(UUID taskId, Integer scaleFactor, String originalFileKey) {
        TaskMessage message = new TaskMessage(taskId, scaleFactor, originalFileKey);
        rabbitTemplate.convertAndSend(RabbitMQConfig.TASKS_QUEUE, message);
    }
}