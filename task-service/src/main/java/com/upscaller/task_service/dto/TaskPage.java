package com.upscaller.task_service.dto;

import org.springframework.data.domain.Page;

import java.util.List;

/** One page of tasks (newest first). */
public record TaskPage(List<TaskResponse> items, int page, int size, long totalElements, int totalPages) {

    public static TaskPage of(Page<?> page, List<TaskResponse> items) {
        return new TaskPage(items, page.getNumber(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }
}
