package com.upscaller.task_service.repository;

import com.upscaller.task_service.domain.TaskEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TaskRepository extends JpaRepository<TaskEntity, UUID> {
    Optional<TaskEntity> findByIdAndUserId(UUID id, String userId);
    List<TaskEntity> findAllByUserIdOrderByCreatedAtDesc(String userId);
}