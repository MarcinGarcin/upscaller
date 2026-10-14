package com.upscaller.inference_worker.integration;

import com.upscaller.inference_worker.dto.ResultMessage;
import com.upscaller.inference_worker.dto.TaskMessage;
import io.minio.GetObjectArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.containers.MinIOContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Full worker flow against real RabbitMQ and MinIO: task on the pool queue -> worker -> result in MinIO and
 * result message; poison messages end in the DLQ. Skipped when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {
        "worker.models-dir=src/test/resources/models",
        "worker.pool=standard,fast",
        "worker.quality-metrics.enabled=true",
        "spring.rabbitmq.listener.simple.retry.enabled=false",
        "spring.rabbitmq.listener.default.retry.enabled=false"
})
class WorkerFlowIntegrationTest {

    @Container
    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:3-management");
    @Container
    static final MinIOContainer MINIO = new MinIOContainer("minio/minio:latest");

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.rabbitmq.host", RABBIT::getHost);
        r.add("spring.rabbitmq.port", RABBIT::getAmqpPort);
        r.add("spring.rabbitmq.username", RABBIT::getAdminUsername);
        r.add("spring.rabbitmq.password", RABBIT::getAdminPassword);
        r.add("minio.url", MINIO::getS3URL);
        r.add("minio.access-key", MINIO::getUserName);
        r.add("minio.secret-key", MINIO::getPassword);
    }

    @Autowired
    RabbitTemplate rabbit;
    @Autowired
    MinioClient minio;
    @Autowired
    com.fasterxml.jackson.databind.ObjectMapper mapper;
    @Autowired
    org.springframework.amqp.core.AmqpAdmin admin;

    private String upload(int w, int h) throws Exception {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                img.setRGB(x, y, (x * 5 % 256) << 16 | (y * 7 % 256) << 8 | 90);
            }
        }
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ImageIO.write(img, "png", o);
        String key = "users/it/" + UUID.randomUUID() + ".png";
        minio.putObject(PutObjectArgs.builder().bucket("upscaling-tasks").object(key)
                .stream(new ByteArrayInputStream(o.toByteArray()), o.size(), -1).contentType("image/png").build());
        return key;
    }

    private ResultMessage awaitResult(UUID id, String status) {
        long end = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < end) {
            Message m = rabbit.receive("upscale.results.queue", 1000);
            if (m == null) {
                continue;
            }
            ResultMessage r;
            try {
                r = mapper.readValue(m.getBody(), ResultMessage.class);
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e);
            }
            if (id.equals(r.getTaskId()) && status.equals(r.getStatus())) {
                return r;
            }
        }
        fail("No " + status + " result for " + id);
        return null;
    }

    @Test
    void taskOnPoolQueueIsProcessedAndResultPublished() throws Exception {
        UUID id = UUID.randomUUID();
        TaskMessage task = new TaskMessage(id, 2, upload(40, 30), "compact-x2", "BALANCED", "it", null);

        rabbit.convertAndSend("upscale.exchange", "upscale.standard", task);

        ResultMessage done = awaitResult(id, "COMPLETED");
        assertEquals("results/" + id + ".png", done.getResultFileKey());
        assertEquals("compact-x2", done.getModelId());
        assertNotNull(done.getProcessingMs());
        assertTrue(done.getResultSizeBytes() > 0);
        assertNotNull(done.getQuality(), "quality metrics enabled");
        try (InputStream in = minio.getObject(GetObjectArgs.builder().bucket("upscaling-tasks")
                .object(done.getResultFileKey()).build())) {
            BufferedImage out = ImageIO.read(in);
            assertEquals(80, out.getWidth());
            assertEquals(60, out.getHeight());
        }
    }

    @Test
    void fastPoolUsesBicubicProfile() throws Exception {
        UUID id = UUID.randomUUID();
        rabbit.convertAndSend("upscale.exchange", "upscale.fast",
                new TaskMessage(id, 2, upload(16, 16), null, "FAST", "it", null));
        assertEquals("bicubic-x2", awaitResult(id, "COMPLETED").getModelId());
    }

    @Test
    void unknownModelFailsPermanently() throws Exception {
        UUID id = UUID.randomUUID();
        rabbit.convertAndSend("upscale.exchange", "upscale.standard",
                new TaskMessage(id, 2, upload(16, 16), "missing-x2", null, "it", null));
        ResultMessage failed = awaitResult(id, "FAILED");
        assertTrue(failed.getErrorMessage().contains("missing-x2"));
    }

    @Test
    void poisonMessageEndsInDeadLetterQueue() {
        MessageProperties p = new MessageProperties();
        p.setContentType("application/json");
        rabbit.send("upscale.exchange", "upscale.standard",
                new Message("this is not json".getBytes(StandardCharsets.UTF_8), p));

        long end = System.currentTimeMillis() + 20_000;
        Message dead = null;
        while (dead == null && System.currentTimeMillis() < end) {
            dead = rabbit.receive("upscale.tasks.standard.dlq", 1000);
        }
        assertNotNull(dead, "poison message must be dead-lettered, not dropped");
        assertEquals("this is not json", new String(dead.getBody(), StandardCharsets.UTF_8));
    }

    @Test
    void workerDeclaresOnlyItsOwnPoolQueues() {
        assertNotNull(admin.getQueueProperties("upscale.tasks.standard"));
        assertNotNull(admin.getQueueProperties("upscale.tasks.fast.dlq"));
        // heavy is not served by this worker, so it never declared it
        assertNull(admin.getQueueProperties("upscale.tasks.heavy"));
    }
}
