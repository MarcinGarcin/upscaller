package com.upscaller.api_gateway.ratelimit;

import com.upscaller.api_gateway.config.GatewayProperties;
import com.upscaller.api_gateway.config.JsonErrors;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;

@Component
public class RateLimitFilter implements GlobalFilter, Ordered {

    private final GatewayProperties props;
    private final BucketManager bucketManager;

    public RateLimitFilter(GatewayProperties props, BucketManager bucketManager) {
        this.props = props;
        this.bucketManager = bucketManager;
    }

    @Override
    public int getOrder() {
        return -10;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        if (!props.rateLimit().enabled() || props.rateLimit().rules() == null || props.rateLimit().rules().isEmpty()) {
            return chain.filter(exchange);
        }

        String path = exchange.getRequest().getPath().value();
        String method = exchange.getRequest().getMethod().name();

        for (GatewayProperties.Rule rule : props.rateLimit().rules()) {
            if (rule.method().equalsIgnoreCase(method) && path.startsWith(rule.path())) {
                return resolveKey(exchange, rule).flatMap(key -> {
                    BucketManager.Decision decision =
                            bucketManager.consume(rule.name() + ":" + key, rule.capacity(), rule.periodSeconds());
                    if (!decision.allowed()) {
                        return JsonErrors.write(exchange, HttpStatus.TOO_MANY_REQUESTS, "Rate limit exceeded",
                                decision.retryAfterSeconds());
                    }
                    return chain.filter(exchange);
                });
            }
        }

        return chain.filter(exchange);
    }

    private Mono<String> resolveKey(ServerWebExchange exchange, GatewayProperties.Rule rule) {
        if (rule.key() == GatewayProperties.KeyType.USER) {
            return ReactiveSecurityContextHolder.getContext()
                    .map(ctx -> "user:" + ctx.getAuthentication().getName())
                    .defaultIfEmpty("ip:" + extractIp(exchange));
        }
        return Mono.just("ip:" + extractIp(exchange));
    }

    private String extractIp(ServerWebExchange exchange) {
        if (props.trustForwardedFor()) {
            String forwarded = exchange.getRequest().getHeaders().getFirst("X-Forwarded-For");
            if (forwarded != null && !forwarded.isBlank()) {
                String firstIp = forwarded.split(",")[0].trim();
                if (!firstIp.isEmpty()) {
                    return firstIp;
                }
            }
        }
        InetSocketAddress remote = exchange.getRequest().getRemoteAddress();
        return (remote != null && remote.getAddress() != null) ? remote.getAddress().getHostAddress() : "unknown";
    }
}