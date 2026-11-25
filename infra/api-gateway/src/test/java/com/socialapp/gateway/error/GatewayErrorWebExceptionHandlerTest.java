package com.socialapp.gateway.error;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ResponseStatusException;

import java.net.ConnectException;

import static org.assertj.core.api.Assertions.assertThat;

class GatewayErrorWebExceptionHandlerTest {

    private GatewayErrorWebExceptionHandler exceptionHandler;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        exceptionHandler = new GatewayErrorWebExceptionHandler();
        objectMapper = new ObjectMapper();
    }

    @Test
    void handlesResponseStatusException503AndReturnsConsistentApiResponse() throws Exception {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/places").build());

        ResponseStatusException ex = new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Downstream service unavailable");
        exceptionHandler.handle(exchange, ex).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(exchange.getResponse().getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
        assertThat(exchange.getResponse().getHeaders().getContentLength()).isGreaterThan(0);

        String body = exchange.getResponse().getBodyAsString().block();
        JsonNode json = objectMapper.readTree(body);
        assertThat(json.get("success").asBoolean()).isFalse();
        assertThat(json.get("message").asText()).isEqualTo("Downstream service unavailable");
        assertThat(json.has("timestamp")).isTrue();
        assertThat(json.get("timestamp").isTextual()).isTrue();
        assertThat(json.get("timestamp").asText()).contains("T");
    }

    @Test
    void handlesConnectExceptionAndReturnsServiceUnavailableApiResponse() throws Exception {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/places").build());

        ConnectException ex = new ConnectException("Connection refused");
        exceptionHandler.handle(exchange, ex).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(exchange.getResponse().getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);

        String body = exchange.getResponse().getBodyAsString().block();
        JsonNode json = objectMapper.readTree(body);
        assertThat(json.get("success").asBoolean()).isFalse();
        assertThat(json.get("message").asText()).contains("Dịch vụ tạm thời không khả dụng");
    }

    @Test
    void handlesGenericExceptionAndReturns500ApiResponse() throws Exception {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/places").build());

        RuntimeException ex = new RuntimeException("Unexpected internal failure");
        exceptionHandler.handle(exchange, ex).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(exchange.getResponse().getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);

        String body = exchange.getResponse().getBodyAsString().block();
        JsonNode json = objectMapper.readTree(body);
        assertThat(json.get("success").asBoolean()).isFalse();
        assertThat(json.get("message").asText()).isEqualTo("Internal Gateway Error");
    }

    @Test
    void unmatchedRoute404_alwaysHasXTraceIdHeader() throws Exception {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/non-existent-unmatched-route").build());

        ResponseStatusException ex = new ResponseStatusException(HttpStatus.NOT_FOUND, "Resource not found");
        exceptionHandler.handle(exchange, ex).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        String traceId = exchange.getResponse().getHeaders().getFirst("X-Trace-Id");
        assertThat(traceId).isNotNull().isNotBlank();
        assertThat(traceId.length()).isGreaterThanOrEqualTo(16);

        String body = exchange.getResponse().getBodyAsString().block();
        JsonNode json = objectMapper.readTree(body);
        assertThat(json.get("success").asBoolean()).isFalse();
        assertThat(json.get("message").asText()).isEqualTo("Resource not found");
    }

    @Test
    void unmatchedRoute404_usesTraceparentIfPresent() throws Exception {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/unknown")
                        .header("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01")
                        .build());

        ResponseStatusException ex = new ResponseStatusException(HttpStatus.NOT_FOUND, "Resource not found");
        exceptionHandler.handle(exchange, ex).block();

        String traceId = exchange.getResponse().getHeaders().getFirst("X-Trace-Id");
        assertThat(traceId).isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
    }

    @Test
    void unmatchedRoute404_usesB3IfNoTraceparent() throws Exception {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/unknown")
                        .header("X-B3-TraceId", "4bf92f3577b34da6")
                        .build());

        ResponseStatusException ex = new ResponseStatusException(HttpStatus.NOT_FOUND, "Resource not found");
        exceptionHandler.handle(exchange, ex).block();

        String traceId = exchange.getResponse().getHeaders().getFirst("X-Trace-Id");
        assertThat(traceId).isEqualTo("4bf92f3577b34da6");
    }

    @Test
    void unmatchedRoute404_usesGatewayTraceIdAttributeIfPresent() throws Exception {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/unknown").build());
        exchange.getAttributes().put("GATEWAY_TRACE_ID", "existing-attribute-trace-id");

        ResponseStatusException ex = new ResponseStatusException(HttpStatus.NOT_FOUND, "Resource not found");
        exceptionHandler.handle(exchange, ex).block();

        String traceId = exchange.getResponse().getHeaders().getFirst("X-Trace-Id");
        assertThat(traceId).isEqualTo("existing-attribute-trace-id");
    }

    @Test
    void unmatchedRoute404_replacesMalformedAndOversizedTraceIds() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/unknown")
                        .header("traceparent", "00-not-a-valid-traceparent")
                        .header("X-B3-TraceId", "a".repeat(256))
                        .header("X-Trace-Id", "x".repeat(256))
                        .build());
        exchange.getResponse().getHeaders().set("X-Trace-Id", "y".repeat(256));

        exceptionHandler.handle(exchange, new ResponseStatusException(HttpStatus.NOT_FOUND, "Resource not found")).block();

        String traceId = exchange.getResponse().getHeaders().getFirst("X-Trace-Id");
        assertThat(traceId).matches("^[0-9a-f]{16}$");
    }
}
