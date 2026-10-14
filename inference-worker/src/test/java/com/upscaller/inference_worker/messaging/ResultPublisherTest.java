package com.upscaller.inference_worker.messaging;

import com.upscaller.inference_worker.config.TopologyProperties;
import com.upscaller.inference_worker.dto.QualityReport;
import com.upscaller.inference_worker.dto.ResultMessage;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class ResultPublisherTest {

    RabbitTemplate template = mock(RabbitTemplate.class);
    ResultPublisher publisher = new ResultPublisher(template, new TopologyProperties());
    UUID id = UUID.randomUUID();

    private ResultMessage sent() {
        ArgumentCaptor<Object> c = ArgumentCaptor.forClass(Object.class);
        verify(template).convertAndSend(eq("upscale.results.queue"), c.capture());
        return (ResultMessage) c.getValue();
    }

    @Test
    void processing() {
        publisher.publishProcessing(id);
        assertEquals("PROCESSING", sent().getStatus());
    }

    @Test
    void completedWithDetails() {
        QualityReport q = new QualityReport(1.0, 2.0, 3.0, 4.0);
        publisher.publishCompleted(id, "results/x.png", "compact-x2", 55, q, 777);
        ResultMessage m = sent();
        assertEquals("COMPLETED", m.getStatus());
        assertEquals("compact-x2", m.getModelId());
        assertEquals(55L, m.getProcessingMs());
        assertEquals(777L, m.getResultSizeBytes());
        assertSame(q, m.getQuality());
    }

    @Test
    void completedSimpleAndFailed() {
        publisher.publishCompleted(id, "k");
        publisher.publishFailed(id, "err");
        ArgumentCaptor<Object> c = ArgumentCaptor.forClass(Object.class);
        verify(template, times(2)).convertAndSend(eq("upscale.results.queue"), c.capture());
        assertEquals("k", ((ResultMessage) c.getAllValues().get(0)).getResultFileKey());
        assertEquals("err", ((ResultMessage) c.getAllValues().get(1)).getErrorMessage());
    }
}
