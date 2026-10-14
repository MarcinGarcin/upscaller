package com.upscaller.inference_worker.service;

import com.upscaller.inference_worker.config.WorkerProperties;
import com.upscaller.inference_worker.dto.TaskMessage;
import com.upscaller.inference_worker.inference.ClassicalUpscaleEngine;
import com.upscaller.inference_worker.inference.EngineSelector;
import com.upscaller.inference_worker.inference.ModelRegistry;
import com.upscaller.inference_worker.model.ModelInfo;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Every supported input format goes through the real worker pipeline (decode -> classical engine -> encode). */
class InputFormatsEndToEndTest {

    @ParameterizedTest
    @CsvSource({
            "quad.png,x2,png,8", "quad.jpg,x2,png,8", "quad.webp,x4,png,8", "quad_cmyk.jpg,x2,png,8",
            "gray.png,x2,png,8", "gray16.png,x4,png,8", "rgb16.png,x2,png,8", "rgba.png,x2,png,8",
            "alpha.webp,x4,png,8", "la.png,x2,png,8", "palette_alpha.png,x2,png,8",
            "orient_6.jpg,x2,png,16", "orient_3.jpg,x2,jpeg,8", "quad.jpg,x2,jpeg,8"})
    void upscalesEveryFormat(String file, String scaleText, String format, int expectedInputHeight) throws Exception {
        int scale = Integer.parseInt(scaleText.substring(1));
        byte[] input;
        try (InputStream in = getClass().getResourceAsStream("/images/" + file)) {
            assertNotNull(in, file);
            input = in.readAllBytes();
        }
        StorageService storage = mock(StorageService.class);
        EngineSelector selector = mock(EngineSelector.class);
        ModelInfo info = new ModelInfo("lanczos-x" + scale, null, scale, "lanczos", 1f, 0, null, "fp32", "cpu", "any",
                null, null, null, true);
        when(selector.select(any(), any(), anyInt())).thenReturn(new EngineSelector.Selection(
                new ModelRegistry.Registered(info, new ClassicalUpscaleEngine(ClassicalUpscaleEngine.Method.LANCZOS)), false));
        when(storage.download(any())).thenReturn(input);
        UpscaleService service = new UpscaleService(storage, selector, new WorkerProperties());

        TaskMessage t = new TaskMessage(UUID.randomUUID(), scale, "users/a/" + file);
        t.setOutputFormat(format);
        UpscaleService.Result r = service.process(t);

        ArgumentCaptor<byte[]> out = ArgumentCaptor.forClass(byte[].class);
        verify(storage).upload(eq(r.resultKey()), out.capture(), eq("jpeg".equals(format) ? "image/jpeg" : "image/png"));
        BufferedImage result = ImageIO.read(new ByteArrayInputStream(out.getValue()));
        assertNotNull(result, file);
        assertEquals(expectedInputHeight * scale, result.getHeight(), file + " height");
        assertTrue(r.resultKey().endsWith("jpeg".equals(format) ? ".jpg" : ".png"));
        if ("png".equals(format) && (file.startsWith("rgba") || file.startsWith("alpha") || file.startsWith("la.")
                || file.startsWith("palette"))) {
            assertTrue(result.getColorModel().hasAlpha(), "alpha must survive: " + file);
        }
    }
}
