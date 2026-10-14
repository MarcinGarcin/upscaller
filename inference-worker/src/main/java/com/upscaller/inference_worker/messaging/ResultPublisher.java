package com.upscaller.inference_worker.messaging;

import com.upscaller.inference_worker.config.TopologyProperties;
import com.upscaller.inference_worker.dto.QualityReport;
import com.upscaller.inference_worker.dto.ResultMessage;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
@RequiredArgsConstructor
public class ResultPublisher {

    private final RabbitTemplate rabbitTemplate;
    private final TopologyProperties topology;

    public void publishProcessing(UUID taskId) {
        send(new ResultMessage(taskId, "PROCESSING", null, null));
    }

    public void publishCompleted(UUID taskId, String resultFileKey) {
        send(new ResultMessage(taskId, "COMPLETED", resultFileKey, null));
    }

    public void publishCompleted(UUID taskId, String resultFileKey, String modelId, long processingMs,
                                 QualityReport quality, long sizeBytes) {
        ResultMessage m = new ResultMessage(taskId, "COMPLETED", resultFileKey, null);
        m.setModelId(modelId);
        m.setProcessingMs(processingMs);
        m.setQuality(quality);
        m.setResultSizeBytes(sizeBytes);
        send(m);
    }

    public void publishFailed(UUID taskId, String errorMessage) {
        send(new ResultMessage(taskId, "FAILED", null, errorMessage));
    }

    private void send(ResultMessage message) {
        rabbitTemplate.convertAndSend(topology.getResultsQueue(), message);
    }
}
