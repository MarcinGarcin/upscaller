package com.upscaller.task_service.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.upscaller.task_service.analysis.ImageAnalyzer;
import com.upscaller.task_service.analysis.ImageFeatures;
import com.upscaller.task_service.domain.TaskEntity;
import com.upscaller.task_service.domain.TaskStatus;
import com.upscaller.task_service.dto.TaskCreateResponse;
import com.upscaller.task_service.dto.TaskMessage;
import com.upscaller.task_service.dto.TaskResponse;
import com.upscaller.task_service.repository.TaskRepository;
import com.upscaller.task_service.routing.Profile;
import com.upscaller.task_service.routing.RoutingDecision;
import com.upscaller.task_service.routing.RoutingService;
import com.upscaller.task_service.routing.SystemStateService;
import com.upscaller.task_service.validation.UploadValidator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.upscaller.task_service.dto.TaskPage;
import com.upscaller.task_service.error.ApiException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class TaskService {

    /**
     * Per-request routing options. {@code strategy} is an experiment override (admin only, checked by the
     * controller); {@code modelId} is an explicit user choice of one model/method and excludes the other two;
     * {@code outputFormat} is png (null) or jpeg.
     */
    public record Options(Profile profile, String strategy, String modelId, String outputFormat, Boolean groundTruth) {
        public static final Options NONE = new Options(null, null, null, null, false);

        public Options(Profile profile, String strategy) {
            this(profile, strategy, null, null, false);
        }

        public Options(Profile profile, String strategy, String modelId) {
            this(profile, strategy, modelId, null, false);
        }

        public Options(Profile profile, String strategy, String modelId, String outputFormat) {
            this(profile, strategy, modelId, outputFormat, false);
        }
    }

    private final StorageService storageService;
    private final TaskRepository taskRepository;
    private final MessagePublisherService messagePublisher;
    private final ImageAnalyzer imageAnalyzer;
    private final RoutingService routingService;
    private final SystemStateService systemState;
    private final ObjectMapper objectMapper;

    /** A downloadable stored file (result), with the metadata needed for correct HTTP headers. */
    public record StoredFile(InputStream stream, long size, String contentType, String filename) {
    }

    /**
     * Create flow: analyse + route (no side effects) -> upload to storage -> save task PENDING -> publish.
     * Every failure after the upload removes the uploaded object again, and a failed publish marks the task FAILED,
     * so neither orphaned objects nor tasks that wait forever are left behind.
     */
    public TaskCreateResponse createTask(MultipartFile file, UploadValidator.ImageType type,
                                         Integer scaleFactor, String userId, Options options) {
        byte[] data;
        try {
            data = file.getBytes();
        } catch (IOException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Could not read the uploaded file");
        }

        boolean groundTruth = Boolean.TRUE.equals(options.groundTruth());
        byte[] inputData = data;
        UploadValidator.ImageType inputType = type;

        if (groundTruth) {
            inputData = downscaleImage(data, scaleFactor);
            inputType = UploadValidator.ImageType.PNG;
        }

        ImageFeatures features = analyze(inputData, inputType);
        RoutingDecision decision = route(features, scaleFactor, options);

        String referenceKey = null;
        String originalKey;

        if (groundTruth) {
            try {
                referenceKey = storageService.upload(file, type, userId);
                originalKey = storageService.uploadBytes(inputData, inputType, userId);
            } catch (Exception e) {
                log.error("Upload to storage failed (user {})", userId, e);
                if (referenceKey != null) deleteQuietly(referenceKey);
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "The image could not be stored; please try again later");
            }
        } else {
            try {
                originalKey = storageService.upload(file, type, userId);
            } catch (Exception e) {
                log.error("Upload to storage failed (user {})", userId, e);
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "The image could not be stored; please try again later");
            }
        }

        return persistAndPublish(features, decision, scaleFactor, userId, originalKey, referenceKey, groundTruth,
                sanitizeFilename(file.getOriginalFilename()), options);
    }

    private RoutingDecision route(ImageFeatures features, Integer scale, Options options) {
        try {
            if (options.modelId() != null) {
                return routingService.routeExplicit(options.modelId(), features, scale);
            }
            return routingService.route(features, scale, options.profile(), options.strategy());
        } catch (ApiException | ResponseStatusException e) {
            throw e;
        } catch (RuntimeException e) {
            log.error("Routing failed", e);
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Could not choose a model for this image");
        }
    }

    /** Keeps only a display-safe last path segment (no control chars, max 255). Null when nothing usable remains. */
    static String sanitizeFilename(String name) {
        if (name == null) {
            return null;
        }
        String n = name.replace('\\', '/');
        n = n.substring(n.lastIndexOf('/') + 1).replaceAll("\\p{Cntrl}", "").trim();
        if (n.isEmpty() || n.equals(".") || n.equals("..")) {
            return null;
        }
        return n.length() > 255 ? n.substring(0, 255) : n;
    }

    private ImageFeatures analyze(byte[] data, UploadValidator.ImageType type) {
        return imageAnalyzer.analyze(data, type.extension.equals("jpg") ? "jpeg" : type.extension);
    }

    private TaskCreateResponse persistAndPublish(ImageFeatures features, RoutingDecision decision, Integer scaleFactor,
                                                 String userId, String fileKey, String referenceKey, boolean groundTruth,
                                                 String originalFilename, Options options) {
        TaskEntity task = TaskEntity.builder()
                .userId(userId)
                .status(TaskStatus.PENDING)
                .scaleFactor(scaleFactor)
                .originalFileKey(fileKey)
                .referenceFileKey(referenceKey)
                .groundTruth(groundTruth)
                .originalFilename(originalFilename)
                .features(features)
                .routedPool(decision.pool())
                .modelId(decision.modelId())
                .routingStrategy(decision.strategy())
                .routingReason(truncate(decision.reason(), 1000))
                .estimatedCostMs(decision.estimatedCostMs())
                .requestedProfile(options.profile() == null ? null : options.profile().name())
                .build();

        try {
            task = taskRepository.save(task);
        } catch (RuntimeException e) {
            log.error("Saving task failed, removing uploaded object {}", fileKey, e);
            deleteQuietly(fileKey);
            if (referenceKey != null) deleteQuietly(referenceKey);
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "The task could not be created");
        }

        TaskMessage message = new TaskMessage(task.getId(), scaleFactor, fileKey, referenceKey, groundTruth,
                decision.modelId(), decision.profile().name(), decision.reason(), featureMap(features), options.outputFormat());
        try {
            messagePublisher.publishTask(message, decision.pool(),
                    MessagePublisherService.priorityFor(features == null ? null : features.megapixels()));
        } catch (RuntimeException e) {
            log.error("Publishing task {} failed", task.getId(), e);
            // The row is already committed: mark it FAILED instead of leaving it PENDING forever.
            try {
                taskRepository.updateTaskStatusIfActive(task.getId(), TaskStatus.FAILED, null,
                        "The task could not be queued for processing");
            } catch (RuntimeException e2) {
                log.error("Could not mark task {} as FAILED (the reaper will)", task.getId(), e2);
            }
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                    "The task could not be queued (task " + task.getId() + " was marked as failed); please try again later");
        }

        return new TaskCreateResponse(task.getId(), task.getStatus().name(), "Task created and queued for processing");
    }


    private void deleteQuietly(String key) {
        try {
            storageService.delete(key);
        } catch (Exception e) {
            log.warn("Could not delete object {}: {}", key, e.toString());
        }
    }

    /** Re-runs a finished task's original image (optionally with another mode) as a NEW task (T-121). */
    public TaskCreateResponse retry(UUID taskId, String userId, Options options) {
        TaskEntity old = owned(taskId, userId);
        if (old.getStatus() == TaskStatus.PENDING || old.getStatus() == TaskStatus.PROCESSING) {
            throw new ApiException(HttpStatus.CONFLICT, "Task is still active");
        }
        byte[] data;
        try (InputStream in = storageService.download(old.getOriginalFileKey())) {
            data = in.readAllBytes();
        } catch (Exception e) {
            throw storageError("original image of task " + taskId, e);
        }
        UploadValidator.ImageType type = typeOfKey(old.getOriginalFileKey());
        ImageFeatures features = analyze(data, type);
        RoutingDecision decision = route(features, old.getScaleFactor(), options);
        String key;
        try {
            key = storageService.uploadBytes(data, type, userId);
        } catch (Exception e) {
            log.error("Upload to storage failed (retry of task {})", taskId, e);
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "The image could not be stored; please try again later");
        }
        return persistAndPublish(features, decision, old.getScaleFactor(), userId, key, old.getReferenceFileKey(),
                Boolean.TRUE.equals(old.getGroundTruth()), old.getOriginalFilename(), options);
    }

    /** Maps a storage failure to a meaningful API error (missing object vs. backend down). */
    static ApiException storageError(String what, Exception e) {
        if (e instanceof io.minio.errors.ErrorResponseException ere && ere.errorResponse() != null
                && ("NoSuchKey".equals(ere.errorResponse().code()) || "NoSuchBucket".equals(ere.errorResponse().code()))) {
            return new ApiException(HttpStatus.NOT_FOUND, "The stored file for " + what + " no longer exists");
        }
        log.error("Storage error while reading {}", what, e);
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Storage is temporarily unavailable; please try again later");
    }

    static UploadValidator.ImageType typeOfKey(String key) {
        String k = key == null ? "" : key.toLowerCase();
        if (k.endsWith(".jpg") || k.endsWith(".jpeg")) return UploadValidator.ImageType.JPEG;
        if (k.endsWith(".webp")) return UploadValidator.ImageType.WEBP;
        return UploadValidator.ImageType.PNG;
    }

    /** Deletes a finished task with its stored objects. */
    public void delete(UUID taskId, String userId) {
        TaskEntity task = owned(taskId, userId);
        if (task.getStatus() == TaskStatus.PENDING || task.getStatus() == TaskStatus.PROCESSING) {
            throw new ApiException(HttpStatus.CONFLICT, "Task is still active");
        }
        try {
            storageService.delete(task.getOriginalFileKey());
            storageService.delete(task.getResultFileKey());
        } catch (Exception e) {
            log.warn("Could not delete objects of task {}: {}", taskId, e.toString());
        }
        taskRepository.delete(task);
    }

    /** Streams the uploaded original (used by the client for before/after comparison). */
    public InputStream downloadOriginal(UUID taskId, String userId) {
        TaskEntity task = owned(taskId, userId);
        try {
            return storageService.download(task.getOriginalFileKey());
        } catch (Exception e) {
            throw storageError("original image of task " + taskId, e);
        }
    }

    public String originalContentType(UUID taskId, String userId) {
        return typeOfKey(owned(taskId, userId).getOriginalFileKey()).contentType;
    }

    /** Streams the uploaded high-resolution reference image (ground truth mode, TH-08). */
    public InputStream downloadReference(UUID taskId, String userId) {
        TaskEntity task = owned(taskId, userId);
        String key = task.getReferenceFileKey();
        if (key == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "No reference image for task " + taskId);
        }
        try {
            return storageService.download(key);
        } catch (Exception e) {
            throw storageError("reference image of task " + taskId, e);
        }
    }

    public String referenceContentType(UUID taskId, String userId) {
        String key = owned(taskId, userId).getReferenceFileKey();
        if (key == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "No reference image for task " + taskId);
        }
        return typeOfKey(key).contentType;
    }

    byte[] downscaleImage(byte[] data, int scaleFactor) {
        try {
            java.awt.image.BufferedImage img = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(data));
            if (img == null) {
                return data;
            }
            int targetW = Math.max(1, img.getWidth() / scaleFactor);
            int targetH = Math.max(1, img.getHeight() / scaleFactor);
            java.awt.image.BufferedImage downscaled = new java.awt.image.BufferedImage(targetW, targetH,
                    img.getColorModel().hasAlpha() ? java.awt.image.BufferedImage.TYPE_INT_ARGB : java.awt.image.BufferedImage.TYPE_INT_RGB);
            java.awt.Graphics2D g = downscaled.createGraphics();
            g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.drawImage(img, 0, 0, targetW, targetH, null);
            g.dispose();
            java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(downscaled, "png", baos);
            return baos.toByteArray();
        } catch (Exception e) {
            log.warn("Downscaling for ground truth failed: {}", e.getMessage());
            return data;
        }
    }

    private TaskEntity owned(UUID taskId, String userId) {
        TaskEntity task = taskRepository.findById(taskId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Task not found"));
        if (!task.getUserId().equals(userId)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "This task belongs to another user");
        }
        return task;
    }

    private Map<String, Object> featureMap(ImageFeatures f) {
        return f == null ? null : objectMapper.convertValue(f, new TypeReference<>() {
        });
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    public TaskResponse getTask(UUID taskId, String userId) {
        TaskEntity task = owned(taskId, userId);
        return new TaskResponse(task, eta(task));
    }

    /** ETA = queue wait of the routed pool + estimated processing cost (PENDING); remaining cost (PROCESSING). */
    Long eta(TaskEntity task) {
        if (task.getEstimatedCostMs() == null || task.getRoutedPool() == null) {
            return null;
        }
        long cost = task.getEstimatedCostMs();
        if (task.getStatus() == TaskStatus.PENDING) {
            double wait = systemState.estimatedWaitMs(task.getRoutedPool(), cost);
            if (wait < 0) {
                return null;
            }
            long elapsedPending = task.getCreatedAt() != null
                    ? Math.max(0, Duration.between(task.getCreatedAt(), Instant.now()).toMillis())
                    : 0;
            long remainingWait = Math.max(0, Math.round(wait) - elapsedPending);
            return remainingWait + cost;
        }
        if (task.getStatus() == TaskStatus.PROCESSING && task.getUpdatedAt() != null) {
            long elapsed = Duration.between(task.getUpdatedAt(), Instant.now()).toMillis();
            return Math.max(0, cost - elapsed);
        }
        return null;
    }

    public static final int MAX_PAGE_SIZE = 100;

    /** One page of the user's tasks, newest first, optionally restricted to one status. */
    public TaskPage listTasks(String userId, TaskStatus status, int page, int size) {
        if (page < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "page must be >= 0");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "size must be between 1 and " + MAX_PAGE_SIZE);
        }
        PageRequest pr = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by("id")));
        var result = status == null
                ? taskRepository.findByUserId(userId, pr)
                : taskRepository.findByUserIdAndStatus(userId, status, pr);
        return TaskPage.of(result, result.getContent().stream().map(t -> new TaskResponse(t, eta(t))).toList());
    }

    /** Opens the result image. 404 unknown/foreign task, 409 not completed (yet), 404 object gone, 503 storage down. */
    public StoredFile downloadResult(UUID taskId, String userId) {
        TaskEntity task = taskRepository.findByIdAndUserId(taskId, userId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Task not found"));

        if (task.getStatus() != TaskStatus.COMPLETED || task.getResultFileKey() == null) {
            throw new ApiException(HttpStatus.CONFLICT, "The result is not available: task status is " + task.getStatus());
        }

        try {
            StorageService.ObjectInfo info = storageService.stat(task.getResultFileKey());
            InputStream stream = storageService.download(task.getResultFileKey());
            String type = info.contentType() == null || info.contentType().isBlank() ? "image/png" : info.contentType();
            return new StoredFile(stream, info.size(), type, resultFilename(task));
        } catch (Exception e) {
            throw storageError("result of task " + taskId, e);
        }
    }

    private static String extensionOf(String key) {
        if (key != null) {
            String k = key.toLowerCase();
            if (k.endsWith(".jpg") || k.endsWith(".jpeg")) {
                return "jpg";
            }
        }
        return "png";
    }

    /** {@code <original-name-without-extension>_x<scale>.<png|jpg>}, or {@code result_<id>_x<scale>.<ext>} without a name. */
    static String resultFilename(TaskEntity task) {
        String base = task.getOriginalFilename();
        if (base != null) {
            int dot = base.lastIndexOf('.');
            if (dot > 0) {
                base = base.substring(0, dot);
            }
        }
        if (base == null || base.isBlank()) {
            base = "result_" + task.getId();
        }
        return base + "_x" + task.getScaleFactor() + "." + extensionOf(task.getResultFileKey());
    }
}
