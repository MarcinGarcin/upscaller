package com.upscaller.task_service.service;

import com.upscaller.task_service.domain.TaskEntity;
import com.upscaller.task_service.domain.TaskStatus;
import com.upscaller.task_service.dto.TaskCreateResponse;
import com.upscaller.task_service.dto.TaskResponse;
import com.upscaller.task_service.repository.TaskRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.InputStream;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class TaskService {

    private final StorageService storageService;
    private final TaskRepository taskRepository;
    private final MessagePublisherService messagePublisher;

    public TaskCreateResponse createTask(MultipartFile file, Integer scaleFactor, String userId) {
        if (scaleFactor != 2 && scaleFactor != 4) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }

        try {
            String fileKey = storageService.upload(file, userId);
            
            TaskEntity task = TaskEntity.builder()
                    .userId(userId)
                    .status(TaskStatus.PENDING)
                    .scaleFactor(scaleFactor)
                    .originalFileKey(fileKey)
                    .build();
            
            task = taskRepository.save(task);
            
            messagePublisher.publishTask(task.getId(), task.getScaleFactor(), task.getOriginalFileKey());
            
            return new TaskCreateResponse(task.getId(), task.getStatus().name(), "Task created and queued for processing");
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    public TaskResponse getTask(UUID taskId, String userId) {
        TaskEntity task = taskRepository.findById(taskId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
                
        if (!task.getUserId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        
        return new TaskResponse(task);
    }

    public List<TaskResponse> getUserTasks(String userId) {
        return taskRepository.findAllByUserIdOrderByCreatedAtDesc(userId)
                .stream()
                .map(TaskResponse::new)
                .collect(Collectors.toList());
    }

    public InputStream downloadResult(UUID taskId, String userId) {
        TaskEntity task = taskRepository.findByIdAndUserId(taskId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));

        if (task.getStatus() != TaskStatus.COMPLETED || task.getResultFileKey() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }

        try {
            return storageService.download(task.getResultFileKey());
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }
}