package com.upscaller.api_gateway.ratelimit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BucketManagerTest {

    private BucketManager bucketManager;

    @BeforeEach
    void setUp() {
        bucketManager = new BucketManager();
    }

    @Test
    void allowsBurstUpToCapacityAndBlocksExceeding() {
        assertTrue(bucketManager.tryConsume("test-client", 3, 60));
        assertTrue(bucketManager.tryConsume("test-client", 3, 60));
        assertTrue(bucketManager.tryConsume("test-client", 3, 60));
        assertFalse(bucketManager.tryConsume("test-client", 3, 60));
    }

    @Test
    void keysAreIndependent() {
        assertTrue(bucketManager.tryConsume("client-a", 1, 60));
        assertFalse(bucketManager.tryConsume("client-a", 1, 60));
        assertTrue(bucketManager.tryConsume("client-b", 1, 60));
    }

    @Test
    void consumeReportsRetryAfterWhenExhausted() {
        assertTrue(bucketManager.consume("retry", 1, 60).allowed());
        BucketManager.Decision d = bucketManager.consume("retry", 1, 60);
        assertFalse(d.allowed());
        assertTrue(d.retryAfterSeconds() >= 1 && d.retryAfterSeconds() <= 60, "was " + d.retryAfterSeconds());
    }

    @Test
    void allowedDecisionHasNoRetryAfter() {
        BucketManager.Decision d = bucketManager.consume("ok", 2, 60);
        assertTrue(d.allowed());
        org.junit.jupiter.api.Assertions.assertEquals(0, d.retryAfterSeconds());
    }
}
