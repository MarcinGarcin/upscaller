package com.upscaller.task_service.service;

import com.upscaller.task_service.dto.TaskResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * SSE for task status. Every subscription is re-checked against the database once a second, so it works with
 * several task-service replicas (the result message may be handled by another instance than the one holding
 * the HTTP connection).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TaskEventService {

    static final long TIMEOUT_MS = 15 * 60 * 1000L;

    private static final class Sub {
        final UUID id;
        final String userId;
        final SseEmitter emitter;
        String lastKey;
        int idleTicks;

        Sub(UUID id, String userId, SseEmitter emitter) {
            this.id = id;
            this.userId = userId;
            this.emitter = emitter;
        }
    }

    private final TaskService taskService;
    private final List<Sub> subs = new CopyOnWriteArrayList<>();

    /** @throws org.springframework.web.server.ResponseStatusException 404/403 like the REST endpoint */
    public SseEmitter subscribe(UUID taskId, String userId) {
        TaskResponse first = taskService.getTask(taskId, userId); // ownership check
        SseEmitter emitter = new SseEmitter(TIMEOUT_MS);
        Sub sub = new Sub(taskId, userId, emitter);
        emitter.onCompletion(() -> subs.remove(sub));
        emitter.onTimeout(() -> subs.remove(sub));
        emitter.onError(e -> subs.remove(sub));
        if (push(sub, first)) {
            subs.add(sub);
        }
        return emitter;
    }

    @Scheduled(fixedDelay = 1000)
    void poll() {
        for (Sub s : subs) {
            try {
                if (!push(s, taskService.getTask(s.id, s.userId))) {
                    subs.remove(s);
                }
            } catch (RuntimeException e) { // task deleted etc.
                subs.remove(s);
                s.emitter.complete();
            }
        }
    }

    int subscriptions() {
        return subs.size();
    }

    /** @return true while the subscription should stay open */
    private boolean push(Sub s, TaskResponse r) {
        Long eta = r.getEtaMs();
        String key = r.getStatus() + "|" + r.getUpdatedAt() + "|" + (eta != null ? eta / 1000 : "null");
        try {
            if (!key.equals(s.lastKey)) {
                s.lastKey = key;
                s.idleTicks = 0;
                s.emitter.send(SseEmitter.event().name("task").data(r, MediaType.APPLICATION_JSON));
            } else if (++s.idleTicks % 15 == 0) {
                s.emitter.send(SseEmitter.event().comment("keep-alive"));
            }
        } catch (IOException | IllegalStateException e) {
            return false; // client went away
        }
        boolean terminal = "COMPLETED".equals(r.getStatus()) || "FAILED".equals(r.getStatus());
        if (terminal) {
            s.emitter.complete();
        }
        return !terminal;
    }
}
