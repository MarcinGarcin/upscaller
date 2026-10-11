package com.upscaller.api_gateway.ratelimit;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class BucketManager {

    /** Outcome of a token consumption; {@code retryAfterSeconds} is 0 when allowed, otherwise &gt;= 1. */
    public record Decision(boolean allowed, long retryAfterSeconds) {}

    private final Map<String, Bucket> cache = new ConcurrentHashMap<>();

    public boolean tryConsume(String key, int capacity, int periodSeconds) {
        return consume(key, capacity, periodSeconds).allowed();
    }

    public Decision consume(String key, int capacity, int periodSeconds) {
        Bucket bucket = cache.computeIfAbsent(key, k -> Bucket.builder()
                .addLimit(Bandwidth.builder()
                        .capacity(capacity)
                        .refillGreedy(capacity, Duration.ofSeconds(periodSeconds))
                        .build())
                .build());
        ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);
        if (probe.isConsumed()) {
            return new Decision(true, 0);
        }
        long seconds = (probe.getNanosToWaitForRefill() + 999_999_999L) / 1_000_000_000L;
        return new Decision(false, Math.max(1, seconds));
    }
}
