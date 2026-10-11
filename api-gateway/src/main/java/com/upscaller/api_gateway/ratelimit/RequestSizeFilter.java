package com.upscaller.api_gateway.ratelimit;

import com.upscaller.api_gateway.config.GatewayProperties;
import com.upscaller.api_gateway.config.JsonErrors;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Rejects requests whose declared {@code Content-Length} exceeds {@code gateway.max-request-bytes}
 * with a JSON 413, before any body is proxied upstream.
 */
@Component
public class RequestSizeFilter implements GlobalFilter, Ordered {

    private final GatewayProperties props;

    public RequestSizeFilter(GatewayProperties props) {
        this.props = props;
    }

    @Override
    public int getOrder() {
        return -20; // before RateLimitFilter (-10): oversized bodies must not consume tokens
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        long length = exchange.getRequest().getHeaders().getContentLength();
        long max = props.maxRequestBytes();
        if (length > max) {
            return JsonErrors.write(exchange, HttpStatus.PAYLOAD_TOO_LARGE,
                    "Request body exceeds the limit of " + max + " bytes", null);
        }
        return chain.filter(exchange);
    }
}
