package com.upscaller.inference_worker.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.upscaller.inference_worker.dto.TaskMessage;
import com.upscaller.inference_worker.messaging.ResultPublisher;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarable;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.retry.MessageRecoverer;
import org.springframework.amqp.support.converter.DefaultJackson2JavaTypeMapper;
import org.springframework.amqp.support.converter.Jackson2JavaTypeMapper;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@Slf4j
@Configuration
public class RabbitConfig {

    public static final Set<String> ALL_POOLS = Set.of("fast", "standard", "heavy");

    // Same converter setup as task-service: resolve types from the listener parameter,
    // not from the __TypeId__ header (which contains the sender's package name).
    @Bean
    public MessageConverter jsonMessageConverter() {
        Jackson2JsonMessageConverter converter = new Jackson2JsonMessageConverter();
        DefaultJackson2JavaTypeMapper mapper = new DefaultJackson2JavaTypeMapper();
        mapper.setTypePrecedence(Jackson2JavaTypeMapper.TypePrecedence.INFERRED);
        converter.setJavaTypeMapper(mapper);
        return converter;
    }

    /** Pools this worker serves ("all" = every configured pool). */
    public static List<String> resolvePools(WorkerProperties props, TopologyProperties topo) {
        List<String> requested = props.getPool().stream().map(String::trim).map(String::toLowerCase).toList();
        if (requested.isEmpty() || requested.contains("all")) {
            return new ArrayList<>(topo.getQueues().keySet());
        }
        for (String p : requested) {
            if (!topo.getQueues().containsKey(p)) {
                throw new IllegalStateException("Unknown worker pool '" + p + "', known: " + topo.getQueues().keySet());
            }
        }
        return requested;
    }

    /** Queue names consumed by {@code TaskListener} (SpEL: {@code #{@workerQueueNames}}). */
    @Bean
    public String[] workerQueueNames(WorkerProperties props, TopologyProperties topo) {
        return resolvePools(props, topo).stream().map(p -> topo.getQueues().get(p)).toArray(String[]::new);
    }

    /**
     * Direct exchange + one queue per served pool, each with a dead-letter queue (T-051/T-103).
     * Must stay argument-compatible with task-service which declares the same queues.
     */
    @Bean
    public Declarables upscaleTopology(WorkerProperties props, TopologyProperties topo) {
        List<Declarable> out = new ArrayList<>();
        DirectExchange exchange = new DirectExchange(topo.getExchange(), true, false);
        DirectExchange dlx = new DirectExchange(topo.getDeadLetterExchange(), true, false);
        out.add(exchange);
        out.add(dlx);
        out.add(new Queue(topo.getResultsQueue(), true));
        for (String pool : resolvePools(props, topo)) {
            String name = topo.getQueues().get(pool);
            Queue q = QueueBuilder.durable(name)
                    .withArgument("x-dead-letter-exchange", topo.getDeadLetterExchange())
                    .withArgument("x-dead-letter-routing-key", name)
                    .withArgument("x-max-priority", topo.getMaxPriority())
                    .build();
            Queue dlq = QueueBuilder.durable(topo.dlq(name)).build();
            Binding b = BindingBuilder.bind(q).to(exchange).with(topo.routingKey(pool));
            Binding db = BindingBuilder.bind(dlq).to(dlx).with(name);
            out.add(q);
            out.add(dlq);
            out.add(b);
            out.add(db);
        }
        return new Declarables(out);
    }

    // Called by Spring AMQP after all retries are exhausted. Publishes FAILED so the task
    // does not stay PENDING/PROCESSING forever, then the message is acknowledged.
    @Bean
    public MessageRecoverer taskFailureRecoverer(ObjectMapper objectMapper, ResultPublisher publisher) {
        return (message, cause) -> {
            TaskMessage task;
            try {
                task = objectMapper.readValue(message.getBody(), TaskMessage.class);
            } catch (IOException e) {
                log.error("Unparseable task message, dead-lettering it", e);
                throw new AmqpRejectAndDontRequeueException("Unparseable task message", e);
            }
            publisher.publishFailed(task.getTaskId(),
                    "Processing failed after retries: " + String.valueOf(cause.getMessage()));
        };
    }
}
