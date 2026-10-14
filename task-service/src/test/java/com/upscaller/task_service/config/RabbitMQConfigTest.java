package com.upscaller.task_service.config;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Queue;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RabbitMQConfigTest {

    @Test
    void declaresExchangeQueuesWithDlqAndBindings() {
        Declarables d = new RabbitMQConfig().upscaleTopology(new TopologyProperties());
        List<Queue> queues = d.getDeclarables().stream().filter(x -> x instanceof Queue).map(x -> (Queue) x).toList();
        List<String> names = queues.stream().map(Queue::getName).toList();
        for (String pool : List.of("fast", "standard", "heavy")) {
            assertTrue(names.contains("upscale.tasks." + pool));
            assertTrue(names.contains("upscale.tasks." + pool + ".dlq"));
        }
        assertTrue(names.contains("upscale.results.queue"));
        Queue heavy = queues.stream().filter(q -> q.getName().equals("upscale.tasks.heavy")).findFirst().orElseThrow();
        assertEquals("upscale.dlx", heavy.getArguments().get("x-dead-letter-exchange"));
        assertEquals("upscale.tasks.heavy", heavy.getArguments().get("x-dead-letter-routing-key"));
        assertEquals(10, heavy.getArguments().get("x-max-priority"));

        List<Binding> bindings = d.getDeclarables().stream().filter(x -> x instanceof Binding).map(x -> (Binding) x).toList();
        assertTrue(bindings.stream().anyMatch(b -> b.getExchange().equals("upscale.exchange")
                && b.getRoutingKey().equals("upscale.heavy") && b.getDestination().equals("upscale.tasks.heavy")));
        assertTrue(bindings.stream().anyMatch(b -> b.getExchange().equals("upscale.dlx")
                && b.getDestination().equals("upscale.tasks.heavy.dlq")));
    }
}
