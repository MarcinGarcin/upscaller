package com.upscaller.task_service.service;

import com.upscaller.task_service.config.TopologyProperties;
import com.upscaller.task_service.dto.TaskMessage;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class MessagePublisherService {

    private final RabbitTemplate rabbitTemplate;
    private final TopologyProperties topology;

    /** Publishes to the default pool (standard) without routing metadata. */
    public void publishTask(UUID taskId, Integer scaleFactor, String originalFileKey) {
        publishTask(new TaskMessage(taskId, scaleFactor, originalFileKey), "standard", 5);
    }

    /** Publishes to {@code upscale.exchange} with routing key {@code upscale.<pool>}. */
    public void publishTask(TaskMessage message, String pool, int priority) {
        if (!topology.getQueues().containsKey(pool)) {
            throw new IllegalArgumentException("Unknown pool: " + pool);
        }
        rabbitTemplate.convertAndSend(topology.getExchange(), topology.routingKey(pool), message, m -> {
            m.getMessageProperties().setPriority(priority);
            return m;
        });
    }

    /** Smaller images first: they are cheap and their latency is the most noticeable. */
    public static int priorityFor(Double megapixels) {
        if (megapixels == null) {
            return 5;
        }
        if (megapixels <= 0.25) {
            return 9;
        }
        if (megapixels <= 1) {
            return 7;
        }
        return megapixels <= 4 ? 5 : 3;
    }
}
