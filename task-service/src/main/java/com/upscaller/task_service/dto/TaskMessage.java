package com.upscaller.task_service.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class TaskMessage {
    private UUID taskId;
    private Integer scaleFactor;
    private String originalFileKey;
}