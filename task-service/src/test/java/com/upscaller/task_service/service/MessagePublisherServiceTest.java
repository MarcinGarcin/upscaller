package com.upscaller.task_service.service;

import com.upscaller.task_service.config.TopologyProperties;
import com.upscaller.task_service.dto.TaskMessage;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class MessagePublisherServiceTest {

    RabbitTemplate template = mock(RabbitTemplate.class);
    MessagePublisherService service = new MessagePublisherService(template, new TopologyProperties());

    @Test
    void publishesToExchangeWithPoolRoutingKeyAndPriority() {
        TaskMessage m = new TaskMessage(UUID.randomUUID(), 2, "k");
        service.publishTask(m, "heavy", 9);

        ArgumentCaptor<MessagePostProcessor> pp = ArgumentCaptor.forClass(MessagePostProcessor.class);
        verify(template).convertAndSend(eq("upscale.exchange"), eq("upscale.heavy"), eq((Object) m), pp.capture());
        Message msg = new Message(new byte[0], new MessageProperties());
        pp.getValue().postProcessMessage(msg);
        assertEquals(9, msg.getMessageProperties().getPriority());
    }

    @Test
    void unknownPoolIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> service.publishTask(new TaskMessage(), "gpu", 5));
        verifyNoInteractions(template);
    }

    @Test
    void legacyOverloadGoesToStandard() {
        service.publishTask(UUID.randomUUID(), 4, "k");
        verify(template).convertAndSend(eq("upscale.exchange"), eq("upscale.standard"), any(Object.class), any(MessagePostProcessor.class));
    }

    @Test
    void smallImagesGetHigherPriority() {
        assertEquals(9, MessagePublisherService.priorityFor(0.1));
        assertEquals(7, MessagePublisherService.priorityFor(0.25 + 0.01));
        assertEquals(5, MessagePublisherService.priorityFor(2.0));
        assertEquals(3, MessagePublisherService.priorityFor(10.0));
        assertEquals(5, MessagePublisherService.priorityFor(null));
    }
}
