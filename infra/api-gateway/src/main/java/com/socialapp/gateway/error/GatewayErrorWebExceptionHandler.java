package com.socialapp.gateway.error;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.socialapp.common.dto.ApiResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.web.reactive.error.ErrorWebExceptionHandler;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Global reactive error handler for API Gateway.
 * Ensures consistent ApiResponse JSON envelope for downstream 5xx, timeouts,
 * connection failures, and 404s.
 */
@Component
@Order(-3)
public class GatewayErrorWebExceptionHandler implements ErrorWebExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GatewayErrorWebExceptionHandler.class);
    private final ObjectMapper objectMapper = com.socialapp.gateway.util.GatewayJsonUtil.mapper();

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable ex) {
        ServerHttpResponse response = exchange.getResponse();
        if (response.isCommitted()) {
            return Mono.error(ex);
        }

        HttpStatus status = HttpStatus.INTERNAL_SERVER_ERROR;
        String message = "Internal Gateway Error";

        if (ex instanceof ResponseStatusException rse) {
            HttpStatus resolved = HttpStatus.resolve(rse.getStatusCode().value());
            if (resolved != null) {
                status = resolved;
            }
            message = rse.getReason() != null ? rse.getReason() : status.getReasonPhrase();
        } else if (ex.getClass().getSimpleName().contains("NotFoundException")) {
            status = HttpStatus.NOT_FOUND;
            message = "Resource not found";
        } else if (ex.getClass().getSimpleName().contains("ConnectException")
                || ex.getClass().getSimpleName().contains("TimeoutException")) {
            status = HttpStatus.SERVICE_UNAVAILABLE;
            message = "Dịch vụ tạm thời không khả dụng. Vui lòng thử lại sau.";
        }

        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);

        // Ensure X-Trace-Id header is present on error responses (including unmatched routes)
        String traceId = response.getHeaders().getFirst("X-Trace-Id");
        if (traceId == null || traceId.isBlank()) {
            traceId = resolveTraceId(exchange);
            response.getHeaders().set("X-Trace-Id", traceId);
        }

        log.error("[GATEWAY_EXCEPTION] traceId={}, status={}, message={}, error={}",
                traceId, status.value(), message, ex.getMessage());

        try {
            byte[] bytes = objectMapper.writeValueAsBytes(ApiResponse.error(message));
            response.getHeaders().setContentLength(bytes.length);
            DataBuffer buffer = response.bufferFactory().wrap(bytes);
            return response.writeWith(Mono.just(buffer));
        } catch (Exception e) {
            byte[] fallback = ("{\"success\":false,\"message\":\"" + message + "\"}").getBytes(StandardCharsets.UTF_8);
            response.getHeaders().setContentLength(fallback.length);
            return response.writeWith(Mono.just(response.bufferFactory().wrap(fallback)));
        }
    }

    private String resolveTraceId(ServerWebExchange exchange) {
        String id = (String) exchange.getAttributes().get("GATEWAY_TRACE_ID");
        if (id != null && !id.isBlank()) {
            return id;
        }
        String traceparent = exchange.getRequest().getHeaders().getFirst("traceparent");
        if (traceparent != null && traceparent.startsWith("00-") && traceparent.length() >= 35) {
            return traceparent.substring(3, 35);
        }
        String b3 = exchange.getRequest().getHeaders().getFirst("X-B3-TraceId");
        if (b3 != null && !b3.isBlank()) {
            return b3;
        }
        String reqTrace = exchange.getRequest().getHeaders().getFirst("X-Trace-Id");
        if (reqTrace != null && !reqTrace.isBlank()) {
            return reqTrace;
        }
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }
}
