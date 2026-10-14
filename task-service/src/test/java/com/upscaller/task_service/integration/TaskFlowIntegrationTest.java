package com.upscaller.task_service.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.upscaller.task_service.domain.TaskEntity;
import com.upscaller.task_service.domain.TaskStatus;
import com.upscaller.task_service.repository.TaskRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageListener;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.MinIOContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Upload -> analysis -> routing -> RabbitMQ queue -> result handling, against real PostgreSQL, RabbitMQ and MinIO.
 * Skipped when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {
        "routing.load-aware.cache-ttl-ms=0",
        "routing.strategy=load-aware",
        "routing.manifest-path=../models/manifest.json"
})
@AutoConfigureMockMvc
@org.springframework.test.context.ActiveProfiles("docker") // PostgreSQL + Flyway migrations + hibernate validate
class TaskFlowIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16-alpine");
    @Container
    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:3-management");
    @Container
    static final MinIOContainer MINIO = new MinIOContainer("minio/minio:latest");

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", PG::getJdbcUrl);
        r.add("spring.datasource.username", PG::getUsername);
        r.add("spring.datasource.password", PG::getPassword);
        r.add("spring.rabbitmq.host", RABBIT::getHost);
        r.add("spring.rabbitmq.port", RABBIT::getAmqpPort);
        r.add("spring.rabbitmq.username", RABBIT::getAdminUsername);
        r.add("spring.rabbitmq.password", RABBIT::getAdminPassword);
        r.add("minio.url", MINIO::getS3URL);
        r.add("minio.access-key", MINIO::getUserName);
        r.add("minio.secret-key", MINIO::getPassword);
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    RabbitTemplate rabbit;
    @Autowired
    AmqpAdmin admin;
    @Autowired
    ConnectionFactory connectionFactory;
    @Autowired
    TaskRepository repo;
    @Autowired
    ObjectMapper mapper;
    @MockBean
    JwtDecoder jwtDecoder;

    final List<SimpleMessageListenerContainer> consumers = new ArrayList<>();

    @BeforeEach
    void purge() {
        for (String q : List.of("fast", "standard", "heavy")) {
            admin.purgeQueue("upscale.tasks." + q, true);
        }
    }

    @AfterEach
    void stopConsumers() {
        consumers.forEach(SimpleMessageListenerContainer::stop);
        consumers.clear();
    }

    static byte[] noisyPng() throws Exception {
        Random r = new Random(7);
        BufferedImage img = new BufferedImage(200, 200, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 200; y++) {
            for (int x = 0; x < 200; x++) {
                int v = r.nextInt(256);
                img.setRGB(x, y, (v << 16) | (v << 8) | v);
            }
        }
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ImageIO.write(img, "png", o);
        return o.toByteArray();
    }

    private MockHttpServletRequestBuilder upload(String scope, String... extra) throws Exception {
        MockHttpServletRequestBuilder b = multipart("/api/v1/tasks")
                .file(new MockMultipartFile("file", "a.png", "image/png", noisyPng())).param("scaleFactor", "2");
        for (int i = 0; i < extra.length; i += 2) {
            b.param(extra[i], extra[i + 1]);
        }
        return b.with(jwt().jwt(j -> j.subject("alice").claim("scope", scope)));
    }

    private UUID create(MockHttpServletRequestBuilder req) throws Exception {
        String body = mvc.perform(req).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(mapper.readTree(body).get("taskId").asText());
    }

    private JsonNode task(UUID id) throws Exception {
        return mapper.readTree(mvc.perform(get("/api/v1/tasks/" + id).with(jwt().jwt(j -> j.subject("alice"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private static void await(BooleanSupplier cond, String what) throws InterruptedException {
        long end = System.currentTimeMillis() + 20_000;
        while (!cond.getAsBoolean()) {
            if (System.currentTimeMillis() > end) {
                fail("Timed out waiting for " + what);
            }
            Thread.sleep(100);
        }
    }

    private List<Message> consume(String pool) throws InterruptedException {
        List<Message> got = new CopyOnWriteArrayList<>();
        SimpleMessageListenerContainer c = new SimpleMessageListenerContainer(connectionFactory);
        c.setQueueNames("upscale.tasks." + pool);
        c.setMessageListener((MessageListener) got::add);
        c.start();
        consumers.add(c);
        await(() -> consumerCount("upscale.tasks." + pool) > 0, "consumer on " + pool);
        return got;
    }

    private int consumerCount(String queue) {
        var p = admin.getQueueProperties(queue);
        return p == null ? 0 : ((Number) p.get("QUEUE_CONSUMER_COUNT")).intValue();
    }

    @Test
    void detailedPhotoIsRoutedToHeavyQueueAndPersistedWithFeatures() throws Exception {
        UUID id = create(upload("ROLE_USER"));

        JsonNode t = task(id);
        assertEquals("heavy", t.get("routedPool").asText());
        assertEquals("quality-x2", t.get("modelId").asText());
        assertEquals("load-aware", t.get("routingStrategy").asText());
        assertTrue(t.get("features").get("edgeDensity").asDouble() > 0.5);
        assertEquals(200, t.get("features").get("width").asInt());
        assertFalse(t.has("etaMs"), "no consumer on the heavy pool -> ETA unknown");

        Message m = rabbit.receive("upscale.tasks.heavy", 5000);
        assertNotNull(m, "task must land in the heavy queue");
        assertEquals(id.toString(), mapper.readTree(m.getBody()).get("taskId").asText());
        assertEquals("quality-x2", mapper.readTree(m.getBody()).get("modelId").asText());
        assertEquals("upscale.heavy", m.getMessageProperties().getReceivedRoutingKey());
        assertEquals(9, m.getMessageProperties().getPriority()); // 0.04 MP -> highest priority

        // JSON columns survive a round trip through PostgreSQL
        TaskEntity e = repo.findById(id).orElseThrow();
        assertEquals(200, e.getFeatures().width());
    }

    @Test
    void fullHeavyQueueMovesNewTasksToCheaperPoolAndSaysSo() throws Exception {
        List<Message> standard = consume("standard");
        consume("fast");
        for (int i = 0; i < 40; i++) {
            rabbit.convertAndSend("upscale.exchange", "upscale.heavy", "{\"filler\":" + i + "}");
        }
        await(() -> {
            var p = admin.getQueueProperties("upscale.tasks.heavy");
            return p != null && ((Number) p.get("QUEUE_MESSAGE_COUNT")).intValue() >= 40;
        }, "heavy backlog");

        UUID id = create(upload("ROLE_USER"));

        JsonNode t = task(id);
        assertEquals("standard", t.get("routedPool").asText());
        // the most expensive model that is cheaper than quality-x2 (compact or edsr, depending on calibration)
        String downgraded = t.get("modelId").asText();
        assertTrue(java.util.Set.of("compact-x2", "edsr-x2").contains(downgraded), downgraded);
        assertTrue(t.get("routingReason").asText().contains("load-aware"), t.get("routingReason").asText());
        assertTrue(t.get("routingReason").asText().contains("downgraded quality-x2 -> " + downgraded));
        await(() -> !standard.isEmpty(), "message on standard queue");
        assertEquals(downgraded, mapper.readTree(standard.get(0).getBody()).get("modelId").asText());
    }

    @Test
    void explicitQualityStaysOnFullHeavyQueue() throws Exception {
        consume("standard");
        consume("fast");
        for (int i = 0; i < 40; i++) {
            rabbit.convertAndSend("upscale.exchange", "upscale.heavy", "{\"filler\":" + i + "}");
        }
        await(() -> {
            var p = admin.getQueueProperties("upscale.tasks.heavy");
            return p != null && ((Number) p.get("QUEUE_MESSAGE_COUNT")).intValue() >= 40;
        }, "heavy backlog");

        UUID id = create(upload("ROLE_USER", "profile", "QUALITY"));
        assertEquals("heavy", task(id).get("routedPool").asText());
    }

    @Test
    void adminCanOverrideStrategy() throws Exception {
        mvc.perform(upload("ROLE_USER", "strategy", "static")).andExpect(status().isForbidden());
        UUID id = create(upload("ROLE_ADMIN", "strategy", "static"));
        JsonNode t = task(id);
        assertEquals("static", t.get("routingStrategy").asText());
        assertEquals("standard", t.get("routedPool").asText());
        assertEquals("compact-x2", t.get("modelId").asText());
    }

    @Test
    void workerResultUpdatesTaskIncludingQuality() throws Exception {
        UUID id = create(upload("ROLE_USER"));
        String result = mapper.writeValueAsString(java.util.Map.of(
                "taskId", id.toString(), "status", "COMPLETED", "resultFileKey", "results/" + id + ".png",
                "modelId", "quality-x2", "processingMs", 4321,
                "quality", java.util.Map.of("psnrVsBicubic", 31.5, "ssimVsBicubic", 0.91,
                        "psnrRoundTrip", 38.25, "ssimRoundTrip", 0.97)));
        rabbit.send("upscale.results.queue", new Message(result.getBytes(),
                new org.springframework.amqp.core.MessageProperties()));
        // content type is needed by the JSON converter
        await(() -> repo.findById(id).map(e -> e.getStatus() == TaskStatus.COMPLETED).orElse(false), "COMPLETED");

        JsonNode t = task(id);
        assertEquals("COMPLETED", t.get("status").asText());
        assertEquals("quality-x2", t.get("processedModelId").asText());
        assertEquals(4321, t.get("processingMs").asLong());
        assertEquals(31.5, t.get("quality").get("psnrVsBicubic").asDouble(), 1e-9);
        assertEquals(0.97, t.get("quality").get("ssimRoundTrip").asDouble(), 1e-9);
        assertFalse(t.has("etaMs"));
    }
}
