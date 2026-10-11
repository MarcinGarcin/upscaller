package com.upscaller.api_gateway.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.web.reactive.error.ErrorWebExceptionHandler;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.ConnectException;
import java.net.UnknownHostException;
import java.util.concurrent.TimeoutException;

/** Turns every unhandled gateway error into the JSON error format (no bare 500 / HTML pages). */
@Component
@Order(-2) // ahead of Spring Boot's DefaultErrorWebExceptionHandler (-1)
public class GatewayErrorHandler implements ErrorWebExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GatewayErrorHandler.class);

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable ex) {
        if (exchange.getResponse().isCommitted()) {
            return Mono.error(ex);
        }
        if (ex instanceof ResponseStatusException rse) {
            HttpStatusCode code = rse.getStatusCode();
            HttpStatus status = HttpStatus.resolve(code.value());
            return JsonErrors.write(exchange, status != null ? status : HttpStatus.INTERNAL_SERVER_ERROR,
                    rse.getReason() != null ? rse.getReason() : "Request failed", null);
        }
        if (hasCause(ex, ConnectException.class) || hasCause(ex, UnknownHostException.class)) {
            log.warn("Upstream unavailable for {}: {}", exchange.getRequest().getPath(), ex.toString());
            return JsonErrors.write(exchange, HttpStatus.SERVICE_UNAVAILABLE, "Upstream service unavailable", null);
        }
        if (hasCause(ex, TimeoutException.class) || hasCause(ex, io.netty.handler.timeout.TimeoutException.class)) {
            log.warn("Upstream timeout for {}: {}", exchange.getRequest().getPath(), ex.toString());
            return JsonErrors.write(exchange, HttpStatus.GATEWAY_TIMEOUT, "Upstream service timed out", null);
        }
        log.error("Unhandled gateway error for {}", exchange.getRequest().getPath(), ex);
        return JsonErrors.write(exchange, HttpStatus.INTERNAL_SERVER_ERROR, "Internal gateway error", null);
    }

    private static boolean hasCause(Throwable t, Class<? extends Throwable> type) {
        for (int i = 0; t != null && i < 10; i++, t = t.getCause()) {
            if (type.isInstance(t)) {
                return true;
            }
        }
        return false;
    }
}
