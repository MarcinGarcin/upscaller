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
    private String originalFilename;
    private String resultFileKey;
    @Column(length = 2048)
    private String errorMessage;

    private String routedPool;
    private String modelId;
    private String routingStrategy;
    @Column(length = 1000)
    private String routingReason;
    private Long estimatedCostMs;

    @JdbcTypeCode(SqlTypes.JSON)
    private ImageFeatures features;
    private String processedModelId;
    private Long processingMs;
    private Long resultSizeBytes;
    private String requestedProfile;
    @JdbcTypeCode(SqlTypes.JSON)
    private QualityReport quality;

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