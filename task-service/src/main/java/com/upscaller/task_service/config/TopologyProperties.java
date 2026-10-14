package com.upscaller.task_service.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.LinkedHashMap;
import java.util.Map;

/** Queue topology (T-103/T-051). Must be identical in inference-worker. */
@Data
@ConfigurationProperties(prefix = "upscale.topology")
public class TopologyProperties {
    private String exchange = "upscale.exchange";
    private String deadLetterExchange = "upscale.dlx";
    private String resultsQueue = "upscale.results.queue";
    private int maxPriority = 10;
    /** pool -> queue name */
    private Map<String, String> queues = defaultQueues();

    private static Map<String, String> defaultQueues() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("fast", "upscale.tasks.fast");
        m.put("standard", "upscale.tasks.standard");
        m.put("heavy", "upscale.tasks.heavy");
        return m;
    }

    public String routingKey(String pool) {
        return "upscale." + pool;
    }

    public String dlq(String queue) {
        return queue + ".dlq";
    }
}
