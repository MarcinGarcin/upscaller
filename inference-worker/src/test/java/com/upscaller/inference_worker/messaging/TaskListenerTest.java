package com.upscaller.inference_worker.messaging;

import com.upscaller.inference_worker.dto.QualityReport;
import com.upscaller.inference_worker.dto.TaskMessage;
import com.upscaller.inference_worker.error.PermanentProcessingException;
import com.upscaller.inference_worker.error.TransientProcessingException;
import com.upscaller.inference_worker.service.UpscaleService;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class TaskListenerTest {

    UpscaleService service = mock(UpscaleService.class);
    ResultPublisher publisher = mock(ResultPublisher.class);
    TaskListener listener = new TaskListener(service, publisher);
    TaskMessage task = new TaskMessage(UUID.randomUUID(), 2, "k");

    @Test
    void successPublishesProcessingThenCompleted() {
        QualityReport q = new QualityReport(30.0, 0.9, 35.0, 0.95);
        when(service.process(task)).thenReturn(new UpscaleService.Result("results/x.png", "compact-x2", 123, q, 999));

        listener.onTask(task);

        InOrder o = inOrder(publisher);
        o.verify(publisher).publishProcessing(eq(task.getTaskId()), any(), any());
        o.verify(publisher).publishCompleted(eq(task.getTaskId()), eq("results/x.png"), eq("compact-x2"),
                eq(123L), eq(q), eq(999L), any(), any(), any());
        verify(publisher, never()).publishFailed(any(), any(), any(), any(), any());
    }

    @Test
    void permanentFailurePublishesFailed() {
        when(service.process(task)).thenThrow(new PermanentProcessingException("bad image"));

        listener.onTask(task);

        verify(publisher).publishProcessing(eq(task.getTaskId()), any(), any());
        verify(publisher).publishFailed(eq(task.getTaskId()), eq("bad image"), any(), any(), any());
        verify(publisher, never()).publishCompleted(any(), any(), any(), anyLong(), any(), anyLong(), any(), any(), any());
    }

    @Test
    void transientFailurePropagatesForRetry() {
        when(service.process(task)).thenThrow(new TransientProcessingException("minio", null));

        assertThrows(TransientProcessingException.class, () -> listener.onTask(task));
        verify(publisher, never()).publishFailed(any(), any());
    }
}
