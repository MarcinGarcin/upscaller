package com.upscaller.task_service.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarable;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.support.converter.DefaultJackson2JavaTypeMapper;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.List;

@Configuration
public class RabbitMQConfig {

    @Bean
    public MessageConverter jsonMessageConverter() {
        Jackson2JsonMessageConverter converter = new Jackson2JsonMessageConverter();
        DefaultJackson2JavaTypeMapper mapper = new DefaultJackson2JavaTypeMapper();
        mapper.setTypePrecedence(DefaultJackson2JavaTypeMapper.TypePrecedence.INFERRED);
        converter.setJavaTypeMapper(mapper);
        return converter;
    }

    /**
     * Direct exchange {@code upscale.exchange}, one queue per pool (routing key {@code upscale.<pool>})
     * and a dead-letter queue per task queue (T-051/T-103). Arguments must match inference-worker.
     */
    @Bean
    public Declarables upscaleTopology(TopologyProperties topo) {
        List<Declarable> out = new ArrayList<>();
        DirectExchange exchange = new DirectExchange(topo.getExchange(), true, false);
        DirectExchange dlx = new DirectExchange(topo.getDeadLetterExchange(), true, false);
        out.add(exchange);
        out.add(dlx);
        out.add(new Queue(topo.getResultsQueue(), true));
        for (var e : topo.getQueues().entrySet()) {
            String pool = e.getKey();
            String name = e.getValue();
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
}
