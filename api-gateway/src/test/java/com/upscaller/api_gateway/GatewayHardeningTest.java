package com.upscaller.api_gateway;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "gateway.rate-limit.rules[0].name=login",
        "gateway.rate-limit.rules[0].method=POST",
        "gateway.rate-limit.rules[0].path=/api/v1/auth/login",
        "gateway.rate-limit.rules[0].capacity=3",
        "gateway.rate-limit.rules[0].period-seconds=60",
        "gateway.rate-limit.rules[0].key=ip",
        "gateway.rate-limit.rules[1].name=upload",
        "gateway.rate-limit.rules[1].method=POST",
        "gateway.rate-limit.rules[1].path=/api/v1/tasks",
        "gateway.rate-limit.rules[1].capacity=2",
        "gateway.rate-limit.rules[1].period-seconds=60",
        "gateway.rate-limit.rules[1].key=user",
        "gateway.cors.allowed-origins=http://localhost:3000",
        "gateway.max-request-bytes=1000",
        "gateway.trust-forwarded-for=true",
        "spring.cloud.gateway.routes[0].id=auth",
        "spring.cloud.gateway.routes[0].uri=http://localhost:1",
        "spring.cloud.gateway.routes[0].predicates[0]=Path=/api/v1/auth/**",
        "spring.cloud.gateway.routes[1].id=tasks",
        "spring.cloud.gateway.routes[1].uri=http://localhost:1",
        "spring.cloud.gateway.routes[1].predicates[0]=Path=/api/v1/tasks/**,/api/v1/tasks"
})
@AutoConfigureWebTestClient
class GatewayHardeningTest {

    @Autowired
    WebTestClient client;
    @MockBean
    ReactiveJwtDecoder decoder;
    @org.springframework.boot.test.web.server.LocalServerPort
    int port;

    private WebTestClient http() {
        return WebTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
    }

    private Jwt jwt(String sub) {
        return new Jwt("t", Instant.now(), Instant.now().plusSeconds(60), Map.of("alg", "none"), Map.of("sub", sub));
    }

    @Test
    void corsPreflightIsAnsweredWithoutAuthentication() {
        http().method(HttpMethod.OPTIONS).uri("/api/v1/tasks")
                .header(HttpHeaders.ORIGIN, "http://localhost:3000")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization,content-type")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:3000")
                .expectHeader().value(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS, v -> assertTrue(v.contains("POST")))
                .expectHeader().value(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, v -> assertTrue(v.toLowerCase().contains("authorization")));
    }

    @Test
    void preflightFromUnknownOriginIsRejected() {
        http().method(HttpMethod.OPTIONS).uri("/api/v1/tasks")
                .header(HttpHeaders.ORIGIN, "http://evil.example")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                .exchange()
                .expectStatus().isForbidden()
                .expectHeader().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN);
    }

    @Test
    void missingTokenGivesJson401() {
        client.get().uri("/api/v1/tasks").exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
                .expectBody().jsonPath("$.status").isEqualTo(401).jsonPath("$.message").isNotEmpty();
    }

    @Test
    void invalidTokenGivesJson401() {
        when(decoder.decode(anyString())).thenReturn(Mono.error(new org.springframework.security.oauth2.jwt.BadJwtException("bad")));
        client.get().uri("/api/v1/tasks").header(HttpHeaders.AUTHORIZATION, "Bearer garbage").exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
                .expectBody().jsonPath("$.error").isEqualTo("Unauthorized");
    }

    @Test
    void securityHeadersArePresent() {
        client.get().uri("/api/v1/tasks").exchange()
                .expectHeader().valueEquals("X-Content-Type-Options", "nosniff")
                .expectHeader().exists("Content-Security-Policy")
                .expectHeader().valueEquals("Referrer-Policy", "no-referrer")
                .expectHeader().valueEquals("X-Frame-Options", "DENY");
    }

    @Test
    void loginIsRateLimitedPerIpWith429AndRetryAfter() {
        for (int i = 0; i < 3; i++) {
            client.post().uri("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).bodyValue("{}")
                    .exchange().expectStatus().value(s -> assertNotEquals(429, s.intValue()));
        }
        client.post().uri("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).bodyValue("{}")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.TOO_MANY_REQUESTS)
                .expectHeader().exists(HttpHeaders.RETRY_AFTER)
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
                .expectBody().jsonPath("$.status").isEqualTo(429);
    }

    @Test
    void uploadLimitIsPerUser() {
        when(decoder.decode("alice")).thenReturn(Mono.just(jwt("alice")));
        when(decoder.decode("bob")).thenReturn(Mono.just(jwt("bob")));
        for (int i = 0; i < 2; i++) {
            client.post().uri("/api/v1/tasks").header(HttpHeaders.AUTHORIZATION, "Bearer alice").exchange()
                    .expectStatus().value(s -> assertNotEquals(429, s.intValue()));
        }
        client.post().uri("/api/v1/tasks").header(HttpHeaders.AUTHORIZATION, "Bearer alice").exchange()
                .expectStatus().isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        client.post().uri("/api/v1/tasks").header(HttpHeaders.AUTHORIZATION, "Bearer bob").exchange()
                .expectStatus().value(s -> assertNotEquals(429, s.intValue()));
    }

    @Test
    void oversizedBodiesAreRejectedEarly() {
        client.post().uri("/api/v1/auth/register").header(HttpHeaders.CONTENT_LENGTH, "5000").exchange()
                .expectStatus().isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE)
                .expectBody().jsonPath("$.status").isEqualTo(413);
    }

    @Test
    void unreachableUpstreamYieldsJson503() {
        when(decoder.decode("carol")).thenReturn(Mono.just(jwt("carol")));
        client.get().uri("/api/v1/tasks/x").header(HttpHeaders.AUTHORIZATION, "Bearer carol").exchange()
                .expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE)
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
                .expectBody().jsonPath("$.status").isEqualTo(503);
    }

    @Test
    void forwardedForHeaderIsUsedForRateLimitingWhenTrusted() {
        String testIp = "198.51.100.42";
        for (int i = 0; i < 3; i++) {
            client.post().uri("/api/v1/auth/login")
                    .header("X-Forwarded-For", testIp + ", 10.0.0.1")
                    .contentType(MediaType.APPLICATION_JSON).bodyValue("{}")
                    .exchange().expectStatus().value(s -> assertNotEquals(429, s.intValue()));
        }
        client.post().uri("/api/v1/auth/login")
                .header("X-Forwarded-For", testIp + ", 10.0.0.1")
                .contentType(MediaType.APPLICATION_JSON).bodyValue("{}")
                .exchange().expectStatus().isEqualTo(HttpStatus.TOO_MANY_REQUESTS);

        // Different IP via X-Forwarded-For is not yet limited
        client.post().uri("/api/v1/auth/login")
                .header("X-Forwarded-For", "198.51.100.99")
                .contentType(MediaType.APPLICATION_JSON).bodyValue("{}")
                .exchange().expectStatus().value(s -> assertNotEquals(429, s.intValue()));
    }
}
