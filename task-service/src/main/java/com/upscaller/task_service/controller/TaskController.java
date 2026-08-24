package com.upscaller.task_service.controller;

import com.upscaller.task_service.dto.TaskCreateResponse;
import com.upscaller.task_service.dto.TaskResponse;
import com.upscaller.task_service.service.TaskService;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/tasks")
@RequiredArgsConstructor
public class TaskController {

    private final TaskService taskService;

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<TaskCreateResponse> uploadTask(
            @RequestParam("file") MultipartFile file,
            @RequestParam("scaleFactor") Integer scaleFactor,
            @AuthenticationPrincipal Jwt jwt) {
        String userId = jwt.getSubject();
        TaskCreateResponse response = taskService.createTask(file, scaleFactor, userId);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(response);
    }

    @GetMapping("/{taskId}")
    public ResponseEntity<TaskResponse> getTaskStatus(
            @PathVariable UUID taskId,
            @AuthenticationPrincipal Jwt jwt) {
        String userId = jwt.getSubject();
        return ResponseEntity.ok(taskService.getTask(taskId, userId));
    }

    @GetMapping
    public ResponseEntity<List<TaskResponse>> getUserTasks(@AuthenticationPrincipal Jwt jwt) {
        String userId = jwt.getSubject();
        return ResponseEntity.ok(taskService.getUserTasks(userId));
    }

    @GetMapping("/{taskId}/download")
    public ResponseEntity<InputStreamResource> downloadResult(
            @PathVariable UUID taskId,
            @AuthenticationPrincipal Jwt jwt) {
        String userId = jwt.getSubject();
        InputStream stream = taskService.downloadResult(taskId, userId);
        
        HttpHeaders headers = new HttpHeaders();
        headers.add(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"result_" + taskId + ".png\"");
        
        return ResponseEntity.ok()
                .headers(headers)
                .contentType(MediaType.IMAGE_PNG)
                .body(new InputStreamResource(stream));
    }
}