package com.upscaller.task_service.domain;

import com.upscaller.task_service.analysis.ImageFeatures;
import com.upscaller.task_service.dto.QualityReport;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "tasks")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TaskEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    
    private String userId;
    
    @Enumerated(EnumType.STRING)
    private TaskStatus status;
    
    private Integer scaleFactor;
    private String originalFileKey;
    /** Sanitised client file name (display / download name only; never used in storage keys). */
    private String originalFilename;
    private String resultFileKey;
    private String errorMessage;

    // --- routing (T-104) ---
    private String routedPool;
    private String modelId;
    private String routingStrategy;
    @Column(length = 1000)
    private String routingReason;
    private Long estimatedCostMs;

    // --- analysis & results (T-102, T-109) ---
    @JdbcTypeCode(SqlTypes.JSON)
    private ImageFeatures features;
    private String processedModelId;
    private Long processingMs;
    private Long resultSizeBytes;
    /** FAST|BALANCED|QUALITY if the user asked for a mode, null for automatic routing. */
    private String requestedProfile;
    @JdbcTypeCode(SqlTypes.JSON)
    private QualityReport quality;

    // --- worker execution & ground truth (TH-06, TH-08) ---
    private Instant startedAt;
    private Instant completedAt;
    private String workerId;
    private Boolean groundTruth;
    private String referenceFileKey;

    @CreationTimestamp
    private Instant createdAt;
    
    @UpdateTimestamp
    private Instant updatedAt;
}