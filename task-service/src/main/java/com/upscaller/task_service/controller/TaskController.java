package com.upscaller.task_service.controller;

import com.upscaller.task_service.domain.TaskStatus;
import com.upscaller.task_service.dto.TaskCreateResponse;
import com.upscaller.task_service.dto.TaskPage;
import com.upscaller.task_service.dto.TaskResponse;
import com.upscaller.task_service.routing.Profile;
import com.upscaller.task_service.routing.RoutingProperties;
import com.upscaller.task_service.routing.RoutingService;
import com.upscaller.task_service.service.TaskEventService;
import com.upscaller.task_service.service.TaskService;
import com.upscaller.task_service.error.ApiException;
import com.upscaller.task_service.validation.UploadValidator;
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
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/tasks")
@RequiredArgsConstructor
public class TaskController {

    private final TaskService taskService;
    private final UploadValidator uploadValidator;
    private final RoutingService routingService;
    private final RoutingProperties routingProperties;
    private final TaskEventService eventService;

    /** Admin = JWT scope or roles claim contains ROLE_ADMIN. */
    static boolean isAdmin(Jwt jwt) {
        if (jwt == null) {
            return false;
        }
        String scope = jwt.getClaimAsString("scope");
        if (scope != null && java.util.Arrays.asList(scope.split(" ")).contains("ROLE_ADMIN")) {
            return true;
        }
        List<String> roles = jwt.getClaimAsStringList("roles");
        return roles != null && roles.contains("ROLE_ADMIN");
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<TaskCreateResponse> uploadTask(
            @RequestParam("file") MultipartFile file,
            @RequestParam("scaleFactor") Integer scaleFactor,
            @RequestParam(value = "profile", required = false) String profile,
            @RequestParam(value = "strategy", required = false) String strategy,
            @RequestParam(value = "modelId", required = false) String modelId,
            @RequestParam(value = "outputFormat", required = false) String outputFormat,
            @RequestParam(value = "groundTruth", required = false, defaultValue = "false") Boolean groundTruth,
            @AuthenticationPrincipal Jwt jwt) {
        String userId = jwt.getSubject();
        if (scaleFactor == null || (scaleFactor != 2 && scaleFactor != 4)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "scaleFactor must be 2 or 4");
        }
        UploadValidator.ImageType type = uploadValidator.validate(file);
        TaskService.Options options = withFormat(parseOptions(profile, strategy, modelId, jwt), outputFormat, groundTruth);
        TaskCreateResponse response = taskService.createTask(file, type, scaleFactor, userId, options);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(response);
    }

    /** png (default) or jpeg; WebP output is not offered (the JVM has no WebP encoder). */
    private static TaskService.Options withFormat(TaskService.Options o, String outputFormat, Boolean groundTruth) {
        String f = null;
        if (outputFormat != null && !outputFormat.isBlank()) {
            switch (outputFormat.trim().toLowerCase(java.util.Locale.ROOT)) {
                case "png" -> f = null;
                case "jpeg", "jpg" -> f = "jpeg";
                default -> throw new ApiException(HttpStatus.BAD_REQUEST,
                        "outputFormat must be png or jpeg (WebP output is not supported)");
            }
        }
        return new TaskService.Options(o.profile(), o.strategy(), o.modelId(), f, Boolean.TRUE.equals(groundTruth));
    }

    private TaskService.Options parseOptions(String profile, String strategy, String modelId, Jwt jwt) {
        if (modelId != null && !modelId.isBlank()) {
            if ((profile != null && !profile.isBlank()) || (strategy != null && !strategy.isBlank())) {
                throw new ApiException(HttpStatus.BAD_REQUEST,
                        "modelId selects the method explicitly and cannot be combined with profile or strategy");
            }
            return new TaskService.Options(null, null, modelId.trim());
        }
        Profile requested;
        try {
            requested = Profile.parse(profile);
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "profile must be one of FAST, BALANCED, QUALITY");
        }
        String strategyOverride = null;
        if (strategy != null && !strategy.isBlank()) {
            if (!routingProperties.isAllowStrategyOverride() || !isAdmin(jwt)) {
                throw new ApiException(HttpStatus.FORBIDDEN, "Routing strategy override is restricted to administrators");
            }
            if (!routingService.knows(strategy)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Unknown routing strategy: " + strategy);
            }
            strategyOverride = strategy;
        }
        return new TaskService.Options(requested, strategyOverride);
    }

    /** Re-runs the original image as a new task, optionally with another mode (compare modes, T-121). */
    @PostMapping("/{taskId}/retry")
    public ResponseEntity<TaskCreateResponse> retry(
            @PathVariable UUID taskId,
            @RequestParam(value = "profile", required = false) String profile,
            @RequestParam(value = "strategy", required = false) String strategy,
            @RequestParam(value = "modelId", required = false) String modelId,
            @RequestParam(value = "outputFormat", required = false) String outputFormat,
            @AuthenticationPrincipal Jwt jwt) {
        TaskService.Options options = withFormat(parseOptions(profile, strategy, modelId, jwt), outputFormat, false);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(taskService.retry(taskId, jwt.getSubject(), options));
    }

    @DeleteMapping("/{taskId}")
    public ResponseEntity<Void> delete(@PathVariable UUID taskId, @AuthenticationPrincipal Jwt jwt) {
        taskService.delete(taskId, jwt.getSubject());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{taskId}/original")
    public ResponseEntity<InputStreamResource> original(@PathVariable UUID taskId, @AuthenticationPrincipal Jwt jwt) {
        String userId = jwt.getSubject();
        String type = taskService.originalContentType(taskId, userId);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(type))
                .body(new InputStreamResource(taskService.downloadOriginal(taskId, userId)));
    }

    @GetMapping("/{taskId}/reference")
    public ResponseEntity<InputStreamResource> reference(@PathVariable UUID taskId, @AuthenticationPrincipal Jwt jwt) {
        String userId = jwt.getSubject();
        String type = taskService.referenceContentType(taskId, userId);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(type))
                .body(new InputStreamResource(taskService.downloadReference(taskId, userId)));
    }

    /** Server-sent events: the current state, then one event per change until the task is final. */
    @GetMapping(value = "/{taskId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@PathVariable UUID taskId, @AuthenticationPrincipal Jwt jwt) {
        return eventService.subscribe(taskId, jwt.getSubject());
    }

    @GetMapping("/{taskId}")
    public ResponseEntity<TaskResponse> getTaskStatus(
            @PathVariable UUID taskId,
            @AuthenticationPrincipal Jwt jwt) {
        String userId = jwt.getSubject();
        return ResponseEntity.ok(taskService.getTask(taskId, userId));
    }

    /** Paginated list, newest first: {@code ?page=0&size=20&status=COMPLETED}. */
    @GetMapping
    public ResponseEntity<TaskPage> getUserTasks(
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "20") int size,
            @RequestParam(value = "status", required = false) String status,
            @AuthenticationPrincipal Jwt jwt) {
        TaskStatus filter = null;
        if (status != null && !status.isBlank()) {
            try {
                filter = TaskStatus.valueOf(status.trim().toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "status must be one of PENDING, PROCESSING, COMPLETED, FAILED");
            }
        }
        return ResponseEntity.ok(taskService.listTasks(jwt.getSubject(), filter, page, size));
    }

    /**
     * {@code attachment; filename="ascii-fallback"; filename*=UTF-8''percent-encoded}. Plain clients (curl -J) use
     * the ASCII name, browsers use the exact UTF-8 name; quotes/backslashes/controls never reach the header.
     */
    static String contentDisposition(String filename) {
        String ascii = filename.replaceAll("[^A-Za-z0-9._ -]", "_");
        StringBuilder sb = new StringBuilder("attachment; filename=\"").append(ascii).append('"');
        if (!ascii.equals(filename)) {
            String encoded = java.net.URLEncoder.encode(filename, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20");
            sb.append("; filename*=UTF-8''").append(encoded);
        }
        return sb.toString();
    }

    @GetMapping("/{taskId}/download")
    public ResponseEntity<InputStreamResource> downloadResult(
            @PathVariable UUID taskId,
            @AuthenticationPrincipal Jwt jwt) {
        TaskService.StoredFile file = taskService.downloadResult(taskId, jwt.getSubject());

        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.CONTENT_DISPOSITION, contentDisposition(file.filename()));
        if (file.size() >= 0) {
            headers.setContentLength(file.size());
        }
        return ResponseEntity.ok()
                .headers(headers)
                .contentType(MediaType.parseMediaType(file.contentType()))
                .body(new InputStreamResource(file.stream()));
    }
}
