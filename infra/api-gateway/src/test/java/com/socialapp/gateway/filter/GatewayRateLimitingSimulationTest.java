package com.socialapp.gateway.filter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class GatewayRateLimitingSimulationTest {

    private SimpleMeterRegistry meterRegistry;
    private RateLimitResponseDecoratorFilter rateLimitDecorator;
    private GatewaySafeLoggingFilter loggingFilter;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        meterRegistry = new SimpleMeterRegistry();
        var beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("meterRegistry", meterRegistry);
        rateLimitDecorator = new RateLimitResponseDecoratorFilter(beanFactory.getBeanProvider(io.micrometer.core.instrument.MeterRegistry.class));
        loggingFilter = new GatewaySafeLoggingFilter("127.0.0.1,::1", beanFactory.getBeanProvider(io.micrometer.tracing.Tracer.class));
        objectMapper = new ObjectMapper();
    }

    @Test
    @DisplayName("AC1: Gọi lặp vượt burstCapacity (5/10) bị chặn bằng HTTP 429, phản hồi nhất quán ApiResponse và Retry-After")
    void burstCallsExceedingRateLimitAreRejectedWithConsistentErrorEnvelope() throws Exception {
        int burstCapacity = 5;
        int totalCalls = 10;
        AtomicInteger tokenBucket = new AtomicInteger(burstCapacity);

        Route authRoute = Route.async()
                .id("auth-service")
                .uri(URI.create("lb://AUTH-SERVICE"))
                .predicate(swe -> true)
                .build();

        // Downstream chain that simulates rate-limiting filter behavior
        GatewayFilterChain rateLimitingChain = exchange -> {
            if (tokenBucket.decrementAndGet() >= 0) {
                // Request allowed
                exchange.getResponse().setStatusCode(HttpStatus.OK);
                return exchange.getResponse().setComplete();
            } else {
                // Request rate-limited
                exchange.getResponse().setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
                return exchange.getResponse().setComplete();
            }
        };

        for (int i = 1; i <= totalCalls; i++) {
            MockServerWebExchange exchange = MockServerWebExchange.from(
                    MockServerHttpRequest.post("/api/auth/login")
                            .header("X-Forwarded-For", "203.0.113.195")
                            .header("Authorization", "Bearer sensitive-access-token")
                            .build());
            exchange.getAttributes().put(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR, authRoute);

            // Execute through loggingFilter -> rateLimitDecorator -> rateLimitingChain
            GatewayFilterChain innerChain = ex -> rateLimitDecorator.filter(ex, rateLimitingChain);
            loggingFilter.filter(exchange, innerChain).block();

            assertThat(exchange.getResponse().getHeaders().getFirst("X-Trace-Id")).isNotBlank();

            if (i <= burstCapacity) {
                // Allowed requests
                assertThat(exchange.getResponse().getStatusCode())
                        .as("Request #" + i + " should be allowed")
                        .isEqualTo(HttpStatus.OK);
            } else {
                // Rejected requests
                assertThat(exchange.getResponse().getStatusCode())
                        .as("Request #" + i + " should be rate-limited")
                        .isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                assertThat(exchange.getResponse().getHeaders().getContentType())
                        .isEqualTo(MediaType.APPLICATION_JSON);
                assertThat(exchange.getResponse().getHeaders().getFirst(HttpHeaders.RETRY_AFTER))
                        .isEqualTo("1");

                String body = exchange.getResponse().getBodyAsString().block();
                JsonNode json = objectMapper.readTree(body);
                assertThat(json.get("success").asBoolean()).isFalse();
                assertThat(json.get("message").asText()).isEqualTo("Too many requests. Please try again later.");
                assertThat(json.has("timestamp")).isTrue();
            }
        }

        // Verify metrics
        int expectedRejections = totalCalls - burstCapacity;
        double rejectedCount = meterRegistry.counter("gateway.ratelimit.rejected", "route_id", "auth-service").count();
        assertThat(rejectedCount).isEqualTo(expectedRejections);
    }
}
