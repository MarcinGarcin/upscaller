package com.upscaller.task_service.config;

import io.minio.MinioClient;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Metrics must not be readable on the public (API) port; only health is anonymous there/on the management port. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "management.server.port=0")
@org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability // metrics export is off in tests by default
class ActuatorExposureTest {

    @MockBean
    MinioClient minioClient;
    @LocalServerPort
    int port;
    @LocalManagementPort
    int managementPort;

    private int get(int p, String path) throws Exception {
        return HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + p + path)).GET().build(),
                HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    @Test
    void prometheusIsNotServedOnThePublicPort() throws Exception {
        assertNotEquals(managementPort, port);
        int status = get(port, "/actuator/prometheus");
        assertTrue(status == 401 || status == 404, "public port answered " + status);
    }

    @Test
    void prometheusIsServedOnTheManagementPort() throws Exception {
        assertEquals(200, get(managementPort, "/actuator/prometheus"));
    }

    @Test
    void healthIsAnonymousOnTheManagementPort() throws Exception {
        int status = get(managementPort, "/actuator/health");
        assertTrue(status == 200 || status == 503, "health answered " + status); // 503 if rabbit is down in the test env
    }

    @Test
    void apiEndpointsStillRequireAuthentication() throws Exception {
        assertEquals(401, get(port, "/api/v1/tasks"));
    }
}
