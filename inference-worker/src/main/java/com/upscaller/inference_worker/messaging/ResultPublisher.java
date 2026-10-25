package com.upscaller.inference_worker.messaging;

import com.upscaller.inference_worker.config.TopologyProperties;
import com.upscaller.inference_worker.dto.QualityReport;
import com.upscaller.inference_worker.dto.ResultMessage;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class ResultPublisher {

    private final RabbitTemplate rabbitTemplate;
    private final TopologyProperties topology;

    public void publishProcessing(UUID taskId) {
        publishProcessing(taskId, null, null);
    }

    public void publishProcessing(UUID taskId, Instant startedAt, String workerId) {
        ResultMessage m = new ResultMessage(taskId, "PROCESSING", null, null);
        m.setStartedAt(startedAt);
        m.setWorkerId(workerId);
        send(m);
    }

    public void publishCompleted(UUID taskId, String resultFileKey) {
        send(new ResultMessage(taskId, "COMPLETED", resultFileKey, null));
    }

    public void publishCompleted(UUID taskId, String resultFileKey, String modelId, long processingMs,
                                 QualityReport quality, long sizeBytes) {
        publishCompleted(taskId, resultFileKey, modelId, processingMs, quality, sizeBytes, null, null, null);
    }

    public void publishCompleted(UUID taskId, String resultFileKey, String modelId, long processingMs,
                                 QualityReport quality, long sizeBytes, String workerId,
                                 Instant startedAt, Instant completedAt) {
        ResultMessage m = new ResultMessage(taskId, "COMPLETED", resultFileKey, null);
        m.setModelId(modelId);
        m.setProcessingMs(processingMs);
        m.setQuality(quality);
        m.setResultSizeBytes(sizeBytes);
        m.setWorkerId(workerId);
        m.setStartedAt(startedAt);
        m.setCompletedAt(completedAt);
        send(m);
    }

    public void publishFailed(UUID taskId, String errorMessage) {
        publishFailed(taskId, errorMessage, null, null, null);
    }

    public void publishFailed(UUID taskId, String errorMessage, String workerId,
                              Instant startedAt, Instant completedAt) {
        ResultMessage m = new ResultMessage(taskId, "FAILED", null, errorMessage);
        m.setWorkerId(workerId);
        m.setStartedAt(startedAt);
        m.setCompletedAt(completedAt);
        send(m);
    }

    private void send(ResultMessage message) {
        rabbitTemplate.convertAndSend(topology.getResultsQueue(), message);
    }
}
