package com.upscaller.task_service.repository;

import com.upscaller.task_service.analysis.ImageFeatures;
import com.upscaller.task_service.domain.TaskEntity;
import com.upscaller.task_service.domain.TaskStatus;
import com.upscaller.task_service.dto.QualityReport;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class TaskRepositoryTest {

    @Autowired
    TaskRepository repo;
    @Autowired
    EntityManager em;

    TaskEntity saved(TaskStatus status, String user) {
        TaskEntity t = repo.saveAndFlush(TaskEntity.builder().userId(user).status(status).scaleFactor(2)
                .originalFileKey("k").build());
        em.clear();
        return t;
    }

    int update(UUID id, TaskStatus s, String key, String err) {
        int n = repo.updateTaskStatusIfActive(id, s, key, err);
        em.flush();
        em.clear();
        return n;
    }

    @Test
    void processingThenCompletedUpdates() {
        TaskEntity t = saved(TaskStatus.PENDING, "alice");
        assertEquals(1, update(t.getId(), TaskStatus.PROCESSING, null, null));
        assertEquals(TaskStatus.PROCESSING, repo.findById(t.getId()).orElseThrow().getStatus());
        assertEquals(1, update(t.getId(), TaskStatus.COMPLETED, "results/x.png", null));
        TaskEntity done = repo.findById(t.getId()).orElseThrow();
        assertEquals(TaskStatus.COMPLETED, done.getStatus());
        assertEquals("results/x.png", done.getResultFileKey());
    }

    @Test
    void finalStatesAreNeverOverwritten() {
        TaskEntity completed = saved(TaskStatus.COMPLETED, "alice");
        assertEquals(0, update(completed.getId(), TaskStatus.PROCESSING, null, null));
        assertEquals(0, update(completed.getId(), TaskStatus.FAILED, null, "late"));
        assertEquals(TaskStatus.COMPLETED, repo.findById(completed.getId()).orElseThrow().getStatus());

        TaskEntity failed = saved(TaskStatus.FAILED, "alice");
        assertEquals(0, update(failed.getId(), TaskStatus.COMPLETED, "k", null));
        assertEquals(TaskStatus.FAILED, repo.findById(failed.getId()).orElseThrow().getStatus());
    }

    @Test
    void unknownTaskUpdatesNothing() {
        assertEquals(0, update(UUID.randomUUID(), TaskStatus.COMPLETED, "k", null));
    }

    @Test
    void failedStoresErrorMessage() {
        TaskEntity t = saved(TaskStatus.PROCESSING, "alice");
        assertEquals(1, update(t.getId(), TaskStatus.FAILED, null, "bad image"));
        assertEquals("bad image", repo.findById(t.getId()).orElseThrow().getErrorMessage());
    }

    @Test
    void ownerQueries() {
        TaskEntity a = saved(TaskStatus.PENDING, "alice");
        saved(TaskStatus.PENDING, "bob");
        assertTrue(repo.findByIdAndUserId(a.getId(), "alice").isPresent());
        assertTrue(repo.findByIdAndUserId(a.getId(), "bob").isEmpty());
        assertEquals(1, repo.findAllByUserIdOrderByCreatedAtDesc("alice").size());
    }

    @Test
    void featuresAndQualityAreStoredAsJson() {
        ImageFeatures f = new ImageFeatures(10, 20, 0.0002, 0.5, 99, 0.5, "png", true,
                0.1, 2, 3, 0.4, 5, 0.6, 0.7, 0.8);
        QualityReport q = new QualityReport(30.0, 0.9, 35.0, 0.95);
        TaskEntity t = repo.saveAndFlush(TaskEntity.builder().userId("alice").status(TaskStatus.PENDING).scaleFactor(2)
                .features(f).quality(q).routedPool("heavy").modelId("quality-x2").routingReason("r").build());
        em.clear();
        TaskEntity loaded = repo.findById(t.getId()).orElseThrow();
        assertEquals(f, loaded.getFeatures());
        assertEquals(q, loaded.getQuality());
        assertEquals("heavy", loaded.getRoutedPool());
    }

    @Test
    void pagingAndStatusFilterAreNewestFirstAndScopedToUser() throws Exception {
        for (int i = 0; i < 5; i++) {
            saved(i % 2 == 0 ? TaskStatus.COMPLETED : TaskStatus.FAILED, "alice");
            Thread.sleep(5);
        }
        saved(TaskStatus.COMPLETED, "bob");
        var first = repo.findByUserId("alice", org.springframework.data.domain.PageRequest.of(0, 2,
                org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "createdAt")));
        assertEquals(5, first.getTotalElements());
        assertEquals(3, first.getTotalPages());
        assertEquals(2, first.getContent().size());
        assertTrue(first.getContent().get(0).getCreatedAt().compareTo(first.getContent().get(1).getCreatedAt()) >= 0);
        var failed = repo.findByUserIdAndStatus("alice", TaskStatus.FAILED,
                org.springframework.data.domain.PageRequest.of(0, 10));
        assertEquals(2, failed.getTotalElements());
    }

    @Test
    void staleActiveTasksAreFound() {
        TaskEntity pending = saved(TaskStatus.PENDING, "alice");
        saved(TaskStatus.COMPLETED, "alice");
        var none = repo.findByStatusInAndUpdatedAtBefore(
                java.util.Set.of(TaskStatus.PENDING, TaskStatus.PROCESSING), java.time.Instant.now().minusSeconds(3600));
        assertTrue(none.isEmpty());
        var stale = repo.findByStatusInAndUpdatedAtBefore(
                java.util.Set.of(TaskStatus.PENDING, TaskStatus.PROCESSING), java.time.Instant.now().plusSeconds(60));
        assertEquals(1, stale.size());
        assertEquals(pending.getId(), stale.get(0).getId());
    }

    @Test
    void originalFilenameIsPersisted() {
        TaskEntity t = repo.saveAndFlush(TaskEntity.builder().userId("alice").status(TaskStatus.PENDING).scaleFactor(2)
                .originalFilename("cat.png").build());
        em.clear();
        assertEquals("cat.png", repo.findById(t.getId()).orElseThrow().getOriginalFilename());
    }
}
