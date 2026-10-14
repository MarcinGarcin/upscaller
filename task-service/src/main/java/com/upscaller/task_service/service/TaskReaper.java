package com.upscaller.task_service.service;

import com.upscaller.task_service.domain.TaskEntity;
import com.upscaller.task_service.domain.TaskStatus;
import com.upscaller.task_service.repository.TaskRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * Fails tasks that have been PENDING/PROCESSING for longer than {@code tasks.timeout} without any state change
 * (lost message, crashed worker, publish that never happened), so clients never wait forever.
 * Expensive jobs get extra time: the limit of a task is {@code timeout + 3 x estimatedCostMs}, so a legitimately
 * long inference (e.g. 25 MP with a heavy model takes over an hour on 2 CPUs) is not failed while it is running.
 */
@Slf4j
@Service
public class TaskReaper {

    private final TaskRepository repository;
    private final Duration timeout;
    static final int COST_FACTOR = 3;

    public TaskReaper(TaskRepository repository, @Value("${tasks.timeout:30m}") Duration timeout) {
        this.repository = repository;
        this.timeout = timeout;
    }

    @Scheduled(fixedDelayString = "${tasks.reaper.interval-ms:60000}", initialDelayString = "${tasks.reaper.interval-ms:60000}")
    public void scheduled() {
        reap(Instant.now());
    }

    /** @return number of tasks that were failed */
    @Transactional
    public int reap(Instant now) {
        List<TaskEntity> stale = repository.findByStatusInAndUpdatedAtBefore(
                Set.of(TaskStatus.PENDING, TaskStatus.PROCESSING), now.minus(timeout));
        int failed = 0;
        String message = "Timed out: no result after " + describe(timeout);
        for (TaskEntity t : stale) {
            long cost = t.getEstimatedCostMs() == null ? 0 : Math.max(0, t.getEstimatedCostMs());
            if (t.getUpdatedAt() != null && t.getUpdatedAt().isAfter(now.minus(timeout).minusMillis(COST_FACTOR * cost))) {
                continue; // expensive job, still within its own allowance
            }
            // conditional update: a result that arrives concurrently wins
            failed += repository.updateTaskStatusIfActive(t.getId(), TaskStatus.FAILED, null, message);
            log.warn("Task {} stuck in {} since {} - marked FAILED", t.getId(), t.getStatus(), t.getUpdatedAt());
        }
        return failed;
    }

    private static String describe(Duration d) {
        long m = d.toMinutes();
        return m >= 1 ? m + " min" : d.toSeconds() + " s";
    }
}
