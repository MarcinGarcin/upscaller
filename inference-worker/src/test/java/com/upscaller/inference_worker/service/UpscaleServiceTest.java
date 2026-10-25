package com.upscaller.inference_worker.service;

import com.upscaller.inference_worker.config.WorkerProperties;
import com.upscaller.inference_worker.dto.TaskMessage;
import com.upscaller.inference_worker.error.PermanentProcessingException;
import com.upscaller.inference_worker.error.TransientProcessingException;
import com.upscaller.inference_worker.inference.EngineSelector;
import com.upscaller.inference_worker.inference.ModelRegistry;
import com.upscaller.inference_worker.inference.UpscaleEngine;
import com.upscaller.inference_worker.model.ModelInfo;
import com.upscaller.inference_worker.model.Profile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class UpscaleServiceTest {

    StorageService storage = mock(StorageService.class);
    EngineSelector selector = mock(EngineSelector.class);
    UpscaleEngine engine = mock(UpscaleEngine.class);
    WorkerProperties props = new WorkerProperties();
    UpscaleService service;

    static byte[] png(int w, int h) throws IOException {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    static TaskMessage task(int scale) {
        return new TaskMessage(UUID.randomUUID(), scale, "users/a/b.png");
    }

    @BeforeEach
    void setUp() {
        service = new UpscaleService(storage, selector, props);
        ModelInfo info = new ModelInfo("compact-x2", "f", 2, "compact", 1f, 64, null, "fp32", "cpu", "any",
                null, null, null, true);
        when(selector.select(any(), any(), anyInt()))
                .thenReturn(new EngineSelector.Selection(new ModelRegistry.Registered(info, engine), false));
        when(engine.upscale(any(), anyInt())).thenAnswer(i -> {
            BufferedImage in = i.getArgument(0);
            int s = i.getArgument(1);
            return new BufferedImage(in.getWidth() * s, in.getHeight() * s, BufferedImage.TYPE_INT_RGB);
        });
    }

    @Test
    void processesImageAndStoresDeterministicKey() throws Exception {
        when(storage.download("users/a/b.png")).thenReturn(png(10, 8));
        TaskMessage t = task(2);
        t.setModelId("compact-x2");
        t.setProfile("QUALITY");

        UpscaleService.Result r = service.process(t);

        assertEquals("results/" + t.getTaskId() + ".png", r.resultKey());
        assertEquals("compact-x2", r.modelId());
        assertNotNull(r.quality(), "metrics are on by default (TH-08)");
        verify(selector).select("compact-x2", Profile.QUALITY, 2);
        ArgumentCaptor<byte[]> bytes = ArgumentCaptor.forClass(byte[].class);
        verify(storage).upload(eq(r.resultKey()), bytes.capture(), eq("image/png"));
        BufferedImage stored = ImageIO.read(new ByteArrayInputStream(bytes.getValue()));
        assertEquals(20, stored.getWidth());
        assertEquals(16, stored.getHeight());
    }

    @Test
    void jpegOutputUsesJpegKeyAndContentType() throws Exception {
        when(storage.download(any())).thenReturn(png(10, 8));
        TaskMessage t = task(2);
        t.setOutputFormat("JPEG");

        UpscaleService.Result r = service.process(t);

        assertEquals("results/" + t.getTaskId() + ".jpg", r.resultKey());
        ArgumentCaptor<byte[]> bytes = ArgumentCaptor.forClass(byte[].class);
        verify(storage).upload(eq(r.resultKey()), bytes.capture(), eq("image/jpeg"));
        assertEquals(0xFF, bytes.getValue()[0] & 0xFF);
        assertEquals(0xD8, bytes.getValue()[1] & 0xFF);
        assertEquals(20, ImageIO.read(new ByteArrayInputStream(bytes.getValue())).getWidth());
    }

    @Test
    void unknownOutputFormatIsPermanentAndNothingIsStored() {
        TaskMessage t = task(2);
        t.setOutputFormat("webp");
        var e = assertThrows(PermanentProcessingException.class, () -> service.process(t));
        assertTrue(e.getMessage().contains("webp"));
        verify(storage, never()).upload(any(), any(), any());
    }

    @Test
    void qualityMetricsComputedWhenEnabled() throws Exception {
        props.getQualityMetrics().setEnabled(true);
        when(storage.download(any())).thenReturn(png(16, 16));
        UpscaleService.Result r = service.process(task(2));
        assertNotNull(r.quality());
        assertNotNull(r.quality().getPsnrRoundTrip());
    }

    @Test
    void qualityMetricsSkippedForHugeOutputs() throws Exception {
        props.getQualityMetrics().setEnabled(true);
        props.getQualityMetrics().setMaxOutputPixels(10);
        when(storage.download(any())).thenReturn(png(16, 16));
        assertNull(service.process(task(2)).quality());
    }

    @Test
    void invalidScaleIsPermanent() {
        assertThrows(PermanentProcessingException.class, () -> service.process(task(3)));
        TaskMessage t = task(2);
        t.setScaleFactor(null);
        assertThrows(PermanentProcessingException.class, () -> service.process(t));
        verifyNoInteractions(storage);
    }

    @Test
    void corruptImageIsPermanent() {
        when(storage.download(any())).thenReturn(new byte[]{1, 2, 3, 4});
        assertThrows(PermanentProcessingException.class, () -> service.process(task(2)));
        verify(storage, never()).upload(any(), any(), any());
    }

    @Test
    void oversizedInputIsRejectedBeforeDecoding() throws Exception {
        props.setMaxInputPixels(50);
        when(storage.download(any())).thenReturn(png(10, 10));
        var e = assertThrows(PermanentProcessingException.class, () -> service.process(task(2)));
        assertTrue(e.getMessage().contains("too large"));
        verifyNoInteractions(engine);
    }

    @Test
    void oversizedOutputIsRejected() throws Exception {
        props.setMaxOutputPixels(100);
        when(storage.download(any())).thenReturn(png(10, 10));
        assertThrows(PermanentProcessingException.class, () -> service.process(task(2)));
    }

    @Test
    void storageFailurePropagatesAsTransient() {
        when(storage.download(any())).thenThrow(new TransientProcessingException("minio down", null));
        assertThrows(TransientProcessingException.class, () -> service.process(task(2)));
    }
}
