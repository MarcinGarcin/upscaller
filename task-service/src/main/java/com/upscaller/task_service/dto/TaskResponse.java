package com.upscaller.task_service.dto;

import com.upscaller.task_service.domain.TaskEntity;
import lombok.Data;

import java.time.Instant;
import java.util.UUID;

@Data
public class TaskResponse {
    private UUID id;
    private String status;
    private Integer scaleFactor;
    private Instant createdAt;
    private Instant updatedAt;

    public TaskResponse(TaskEntity entity) {
        this.id = entity.getId();
        this.status = entity.getStatus().name();
        this.scaleFactor = entity.getScaleFactor();
        this.createdAt = entity.getCreatedAt();
        this.updatedAt = entity.getUpdatedAt();
    }
}