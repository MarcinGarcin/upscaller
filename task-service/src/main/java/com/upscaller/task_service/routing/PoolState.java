package com.upscaller.task_service.routing;

/**
 * Observed state of one pool queue.
 *
 * @param queueDepth ready messages waiting in queue
 * @param inFlight tasks currently being processed (unacked)
 * @param consumers active worker consumers
 * @param avgCostMs running average cost of tasks routed to the pool (0 = unknown)
 */
public record PoolState(String pool, long queueDepth, long inFlight, int consumers, double avgCostMs) {

    public PoolState(String pool, long queueDepth, int consumers, double avgCostMs) {
        this(pool, queueDepth, 0, consumers, avgCostMs);
    }

    public boolean served() {
        return consumers > 0;
    }

    public long totalBacklog() {
        return queueDepth + inFlight;
    }

    /** (queueDepth + inFlight) x avgCost / consumers; infinity if nobody consumes a non-empty queue. */
    public double waitMs(double fallbackCostMs) {
        long backlog = totalBacklog();
        if (backlog <= 0) {
            return 0;
        }
        if (consumers <= 0) {
            return Double.POSITIVE_INFINITY;
        }
        double cost = avgCostMs > 0 ? avgCostMs : fallbackCostMs;
        return backlog * cost / consumers;
    }
}
