package com.upscaller.api_gateway.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.header.ReferrerPolicyServerHttpHeadersWriter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsConfigurationSource;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;

import java.time.Duration;

@Configuration
@EnableWebFluxSecurity
public class SecurityConfig {

    @Bean
    public SecurityWebFilterChain springSecurityFilterChain(ServerHttpSecurity http, CorsConfigurationSource cors) {
        http
            .csrf(ServerHttpSecurity.CsrfSpec::disable)
            .cors(c -> c.configurationSource(cors))
            .headers(h -> h
                .contentSecurityPolicy(csp -> csp.policyDirectives("default-src 'none'; frame-ancestors 'none'"))
                .referrerPolicy(r -> r.policy(ReferrerPolicyServerHttpHeadersWriter.ReferrerPolicy.NO_REFERRER)))
            .authorizeExchange(exchanges -> exchanges
                .pathMatchers(HttpMethod.POST, "/api/v1/auth/login", "/api/v1/auth/register", "/api/v1/auth/refresh").permitAll()
                .pathMatchers("/actuator/health/**").permitAll()
                .anyExchange().authenticated()
            )
            .exceptionHandling(e -> e
                .authenticationEntryPoint((exchange, ex) -> JsonErrors.write(exchange, HttpStatus.UNAUTHORIZED,
                        "Missing or invalid access token", null))
                .accessDeniedHandler((exchange, ex) -> JsonErrors.write(exchange, HttpStatus.FORBIDDEN,
                        "Access denied", null)))
            .oauth2ResourceServer(oauth2 -> oauth2
                .jwt(Customizer.withDefaults())
                .authenticationEntryPoint((exchange, ex) -> JsonErrors.write(exchange, HttpStatus.UNAUTHORIZED,
                        "Missing or invalid access token", null))
            );
        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource(GatewayProperties props) {
        GatewayProperties.Cors c = props.cors();
        CorsConfiguration cfg = new CorsConfiguration();
        cfg.setAllowedOrigins(c.allowedOrigins());
        cfg.setAllowedMethods(c.allowedMethods());
        cfg.setAllowedHeaders(c.allowedHeaders());
        cfg.setExposedHeaders(java.util.List.of("Retry-After", "Content-Disposition"));
        cfg.setMaxAge(Duration.ofSeconds(c.maxAgeSeconds()));
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cfg);
        return source;
    }
}