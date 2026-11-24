package com.socialapp.gateway.filter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RateLimitResponseDecoratorFilterTest {

    private SimpleMeterRegistry meterRegistry;
    private RateLimitResponseDecoratorFilter filter;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        meterRegistry = new SimpleMeterRegistry();
        var beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("meterRegistry", meterRegistry);
        filter = new RateLimitResponseDecoratorFilter(beanFactory.getBeanProvider(io.micrometer.core.instrument.MeterRegistry.class));
        objectMapper = new ObjectMapper();
    }

    @Test
    void intercepts429SetCompleteAndReturnsConsistentApiResponseJson() throws Exception {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/auth/login").build());

        Route route = Route.async()
                .id("auth-service")
                .uri(URI.create("http://localhost:8081"))
                .predicate(swe -> true)
                .build();
        exchange.getAttributes().put(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR, route);

        GatewayFilterChain chain = mock(GatewayFilterChain.class);
        when(chain.filter(any(ServerWebExchange.class))).thenAnswer(invocation -> {
            ServerWebExchange swe = invocation.getArgument(0);
            swe.getResponse().setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
            return swe.getResponse().setComplete();
        });

        filter.filter(exchange, chain).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(exchange.getResponse().getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
        assertThat(exchange.getResponse().getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("1");
        assertThat(exchange.getResponse().getHeaders().getContentLength()).isGreaterThan(0);

        String body = exchange.getResponse().getBodyAsString().block();
        assertThat(body).isNotBlank();

        JsonNode json = objectMapper.readTree(body);
        assertThat(json.get("success").asBoolean()).isFalse();
        assertThat(json.get("message").asText()).isEqualTo("Too many requests. Please try again later.");
        assertThat(json.has("timestamp")).isTrue();
        assertThat(json.get("timestamp").isTextual()).isTrue();
        assertThat(json.get("timestamp").asText()).contains("T");

        // Check metric incremented
        double count = meterRegistry.counter("gateway.ratelimit.rejected", "route_id", "auth-service").count();
        assertThat(count).isEqualTo(1.0);
    }

    @Test
    void doesNotOverrideDownstream429OtpLockout() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/auth/login").build());

        // Mark that downstream client response attribute is present
        exchange.getAttributes().put(ServerWebExchangeUtils.CLIENT_RESPONSE_ATTR, mock(org.springframework.web.reactive.function.client.ClientResponse.class));

        GatewayFilterChain chain = mock(GatewayFilterChain.class);
        when(chain.filter(any(ServerWebExchange.class))).thenAnswer(invocation -> {
            ServerWebExchange swe = invocation.getArgument(0);
            swe.getResponse().setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
            DataBuffer raw = swe.getResponse().bufferFactory().wrap("{\"success\":false,\"message\":\"OTP cooldown - try again in 60s\"}".getBytes(StandardCharsets.UTF_8));
            return swe.getResponse().writeWith(Mono.just(raw));
        });

        filter.filter(exchange, chain).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        String body = exchange.getResponse().getBodyAsString().block();
        assertThat(body).isEqualTo("{\"success\":false,\"message\":\"OTP cooldown - try again in 60s\"}");
        // Metric should NOT be incremented for downstream 429
        assertThat(meterRegistry.find("gateway.ratelimit.rejected").counter()).isNull();
    }

    @Test
    void intercepts429WriteWithAndReplacesBodyWithApiResponseJson() throws Exception {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/places").build());

        GatewayFilterChain chain = mock(GatewayFilterChain.class);
        when(chain.filter(any(ServerWebExchange.class))).thenAnswer(invocation -> {
            ServerWebExchange swe = invocation.getArgument(0);
            swe.getResponse().setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
            DataBuffer raw = swe.getResponse().bufferFactory().wrap("Raw 429".getBytes(StandardCharsets.UTF_8));
            return swe.getResponse().writeWith(Mono.just(raw));
        });

        filter.filter(exchange, chain).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(exchange.getResponse().getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
        assertThat(exchange.getResponse().getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("1");

        String body = exchange.getResponse().getBodyAsString().block();
        JsonNode json = objectMapper.readTree(body);
        assertThat(json.get("success").asBoolean()).isFalse();
        assertThat(json.get("message").asText()).isEqualTo("Too many requests. Please try again later.");
    }

    @Test
    void preservesExistingRetryAfterHeaderIfAlreadySet() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/places").build());
        exchange.getResponse().getHeaders().set(HttpHeaders.RETRY_AFTER, "5");

        GatewayFilterChain chain = mock(GatewayFilterChain.class);
        when(chain.filter(any(ServerWebExchange.class))).thenAnswer(invocation -> {
            ServerWebExchange swe = invocation.getArgument(0);
            swe.getResponse().setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
            return swe.getResponse().setComplete();
        });

        filter.filter(exchange, chain).block();

        assertThat(exchange.getResponse().getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("5");
    }

    @Test
    void doesNotModifyNon429SuccessfulResponses() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/places").build());

        GatewayFilterChain chain = mock(GatewayFilterChain.class);
        when(chain.filter(any(ServerWebExchange.class))).thenAnswer(invocation -> {
            ServerWebExchange swe = invocation.getArgument(0);
            swe.getResponse().setStatusCode(HttpStatus.OK);
            DataBuffer data = swe.getResponse().bufferFactory().wrap("{\"places\":[]}".getBytes(StandardCharsets.UTF_8));
            return swe.getResponse().writeWith(Mono.just(data));
        });

        filter.filter(exchange, chain).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.OK);
        String body = exchange.getResponse().getBodyAsString().block();
        assertThat(body).isEqualTo("{\"places\":[]}");
        assertThat(meterRegistry.find("gateway.ratelimit.rejected").counter()).isNull();
    }
}
