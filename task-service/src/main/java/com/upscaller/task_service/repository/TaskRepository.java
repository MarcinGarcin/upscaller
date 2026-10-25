package com.upscaller.task_service.repository;

import com.upscaller.task_service.domain.TaskEntity;
import com.upscaller.task_service.domain.TaskStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TaskRepository extends JpaRepository<TaskEntity, UUID> {
    Optional<TaskEntity> findByIdAndUserId(UUID id, String userId);
    List<TaskEntity> findAllByUserIdOrderByCreatedAtDesc(String userId);
    Page<TaskEntity> findByUserId(String userId, Pageable pageable);
    Page<TaskEntity> findByUserIdAndStatus(String userId, TaskStatus status, Pageable pageable);
    /** Active tasks that have not changed state since {@code cutoff} (reaper). */
    List<TaskEntity> findByStatusInAndUpdatedAtBefore(java.util.Collection<TaskStatus> statuses, java.time.Instant cutoff);
    List<TaskEntity> findByStatusAndUpdatedAtAfter(TaskStatus status, java.time.Instant since);
    long countByStatus(TaskStatus status);
    long countByStatusAndRoutedPool(TaskStatus status, String routedPool);

    // Only updates tasks that are not already in a final state.
    // Uses fully qualified enum constants (not string literals) for an @Enumerated(STRING) field.
    // Must be called inside a transaction (see MessageListenerService).
    @Modifying
    @Query("UPDATE TaskEntity t SET t.status = :status, t.resultFileKey = :resultKey, t.errorMessage = :error, t.updatedAt = CURRENT_INSTANT " +
           "WHERE t.id = :id AND t.status NOT IN (" +
           "com.upscaller.task_service.domain.TaskStatus.COMPLETED, " +
           "com.upscaller.task_service.domain.TaskStatus.FAILED)")
    int updateTaskStatusIfActive(@Param("id") UUID id,
                                 @Param("status") TaskStatus status,
                                 @Param("resultKey") String resultKey,
                                 @Param("error") String error);
}
