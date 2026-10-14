package com.upscaller.inference_worker.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.upscaller.inference_worker.messaging.ResultPublisher;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Declarable;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.retry.MessageRecoverer;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.*;

class RabbitConfigTest {

    RabbitConfig config = new RabbitConfig();
    ResultPublisher publisher = mock(ResultPublisher.class);
    MessageRecoverer recoverer = config.taskFailureRecoverer(new ObjectMapper(), publisher);

    static Message msg(String body) {
        return new Message(body.getBytes(StandardCharsets.UTF_8), new MessageProperties());
    }

    @Test
    void recovererPublishesFailedAfterRetriesExhausted() {
        UUID id = UUID.randomUUID();
        recoverer.recover(msg("{\"taskId\":\"" + id + "\",\"scaleFactor\":2,\"futureField\":1}"),
                new RuntimeException("boom"));
        verify(publisher).publishFailed(eq(id), contains("boom"));
    }

    @Test
    void recovererDeadLettersUnparseableMessages() {
        assertThrows(AmqpRejectAndDontRequeueException.class,
                () -> recoverer.recover(msg("not json"), new RuntimeException("x")));
        verifyNoInteractions(publisher);
    }

    @Test
    void poolResolution() {
        TopologyProperties topo = new TopologyProperties();
        WorkerProperties props = new WorkerProperties();
        assertEquals(List.of("fast", "standard", "heavy"), RabbitConfig.resolvePools(props, topo));
        props.setPool(List.of("Heavy"));
        assertEquals(List.of("heavy"), RabbitConfig.resolvePools(props, topo));
        assertArrayEquals(new String[]{"upscale.tasks.heavy"}, config.workerQueueNames(props, topo));
        props.setPool(List.of("gpu"));
        assertThrows(IllegalStateException.class, () -> RabbitConfig.resolvePools(props, topo));
    }

    @Test
    void topologyDeclaresOnlyServedPoolsWithDeadLetterQueues() {
        TopologyProperties topo = new TopologyProperties();
        WorkerProperties props = new WorkerProperties();
        props.setPool(List.of("fast"));
        Declarables d = config.upscaleTopology(props, topo);
        List<String> queues = d.getDeclarables().stream().filter(x -> x instanceof Queue)
                .map(x -> ((Queue) x).getName()).toList();
        assertTrue(queues.contains("upscale.tasks.fast"));
        assertTrue(queues.contains("upscale.tasks.fast.dlq"));
        assertTrue(queues.contains("upscale.results.queue"));
        assertFalse(queues.contains("upscale.tasks.heavy"));
        Queue fast = d.getDeclarables().stream().filter(x -> x instanceof Queue q && q.getName().equals("upscale.tasks.fast"))
                .map(x -> (Queue) x).findFirst().orElseThrow();
        assertEquals("upscale.dlx", fast.getArguments().get("x-dead-letter-exchange"));
        assertEquals(10, fast.getArguments().get("x-max-priority"));
    }
}
