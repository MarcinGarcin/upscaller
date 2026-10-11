package com.upscaller.api_gateway.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.util.List;

@Validated
@ConfigurationProperties(prefix = "gateway")
public record GatewayProperties(
        @Valid Cors cors,
        @Valid RateLimit rateLimit,
        @Min(1) long maxRequestBytes,
        boolean trustForwardedFor
) {
    public GatewayProperties {
        if (cors == null) cors = new Cors(null, null, null, 3600);
        if (rateLimit == null) rateLimit = new RateLimit(true, List.of());
        if (maxRequestBytes <= 0) maxRequestBytes = 27_000_000L;
    }

    public enum KeyType {
        IP,
        USER
    }

    public record Cors(
            @DefaultValue({"http://localhost:3000", "http://localhost:5173"}) List<String> allowedOrigins,
            @DefaultValue({"GET", "POST", "DELETE", "OPTIONS"}) List<String> allowedMethods,
            @DefaultValue({"Authorization", "Content-Type", "Accept"}) List<String> allowedHeaders,
            @Min(0) long maxAgeSeconds
    ) {}

    public record RateLimit(
        boolean enabled,
        List<@Valid Rule> rules
        ) {
        public RateLimit {
                if (rules == null) {
                rules = List.of();
                }
        }
 }

    public record Rule(
            @NotBlank String name,
            @NotBlank String method,
            @NotBlank String path,
            @Min(1) int capacity,
            @Min(1) int periodSeconds,
            @NotNull KeyType key
    ) {}
}