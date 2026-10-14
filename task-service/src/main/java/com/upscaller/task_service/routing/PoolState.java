package com.upscaller.task_service.routing;

/**
 * Observed state of one pool queue.
 *
 * @param avgCostMs running average cost of tasks routed to the pool (0 = unknown)
 */
public record PoolState(String pool, long queueDepth, int consumers, double avgCostMs) {

    public boolean served() {
        return consumers > 0;
    }

    /** queueDepth x avgCost / consumers; infinity if nobody consumes a non-empty queue. */
    public double waitMs(double fallbackCostMs) {
        if (queueDepth <= 0) {
            return 0;
        }
        if (consumers <= 0) {
            return Double.POSITIVE_INFINITY;
        }
        double cost = avgCostMs > 0 ? avgCostMs : fallbackCostMs;
        return queueDepth * cost / consumers;
    }
}
