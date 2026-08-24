package com.upscaller.task_service.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class TaskCreateResponse {
    private UUID taskId;
    private String status;
    private String message;
}