package com.socialapp.gateway.filter;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GatewaySafeLoggingFilterTest {

    private Tracer tracer;
    private GatewaySafeLoggingFilter filter;
    private GatewayFilterChain chain;

    @BeforeEach
    void setUp() {
        tracer = mock(Tracer.class);
        var beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("tracer", tracer);
        filter = new GatewaySafeLoggingFilter("127.0.0.1,::1", beanFactory.getBeanProvider(Tracer.class));
        chain = mock(GatewayFilterChain.class);
        when(chain.filter(any(ServerWebExchange.class))).thenReturn(Mono.empty());
    }

    @Test
    void attachesTraceIdHeaderToResponseUsingTracerSpan() {
        Span span = mock(Span.class);
        TraceContext context = mock(TraceContext.class);
        when(context.traceId()).thenReturn("4bf92f3577b34da6a3ce929d0e0e4736");
        when(span.context()).thenReturn(context);
        when(tracer.currentSpan()).thenReturn(span);

        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/places")
                        .header("Authorization", "Bearer sensitive-access-token-12345")
                        .build());

        filter.filter(exchange, chain).block();

        assertThat(exchange.getResponse().getHeaders().getFirst("X-Trace-Id"))
                .isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
    }

    @Test
    void fallsBackToTraceparentHeaderWhenTracerReturnsNull() {
        when(tracer.currentSpan()).thenReturn(null);

        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/places")
                        .header("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01")
                        .build());

        filter.filter(exchange, chain).block();

        assertThat(exchange.getResponse().getHeaders().getFirst("X-Trace-Id"))
                .isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
    }

    @Test
    void generatesSyntheticTraceIdWhenNoHeaderOrSpanAvailable() {
        when(tracer.currentSpan()).thenReturn(null);

        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/places").build());

        filter.filter(exchange, chain).block();

        String traceId = exchange.getResponse().getHeaders().getFirst("X-Trace-Id");
        assertThat(traceId).isNotBlank().hasSize(16);
    }

    @Test
    void ignoresMalformedAndOversizedClientTraceIds() {
        when(tracer.currentSpan()).thenReturn(null);
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/places")
                        .header("traceparent", "00-zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz-00f067aa0ba902b7-01")
                        .header("X-B3-TraceId", "b".repeat(256))
                        .header("X-Trace-Id", "trace-" + "c".repeat(256))
                        .build());

        filter.filter(exchange, chain).block();

        String traceId = exchange.getResponse().getHeaders().getFirst("X-Trace-Id");
        assertThat(traceId).matches("^[0-9a-f]{16}$");
        assertThat((String) exchange.getAttribute("GATEWAY_TRACE_ID")).isEqualTo(traceId);
    }

    @Test
    void logsSafelyOnRateLimitAndErrorStatusesWithoutThrowing() {
        MockServerWebExchange rateLimitExchange = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/auth/login")
                        .header("Authorization", "Bearer secret-token")
                        .build());
        when(chain.filter(rateLimitExchange)).thenAnswer(inv -> {
            rateLimitExchange.getResponse().setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
            return Mono.empty();
        });
        filter.filter(rateLimitExchange, chain).block();
        assertThat(rateLimitExchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);

        MockServerWebExchange errorExchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/places").build());
        when(chain.filter(errorExchange)).thenAnswer(inv -> {
            errorExchange.getResponse().setStatusCode(HttpStatus.INTERNAL_SERVER_ERROR);
            return Mono.empty();
        });
        filter.filter(errorExchange, chain).block();
        assertThat(errorExchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    }

    @Test
    void runsAtOrderMinus200BeforeJwtAuthFilter() {
        assertThat(filter.getOrder()).isEqualTo(-200);
    }

    @Test
    void logsSafelyWhenDownstreamThrowsConnectionException() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/places").build());
        when(chain.filter(any(ServerWebExchange.class))).thenReturn(Mono.error(new java.net.ConnectException("Connection refused")));

        filter.filter(exchange, chain).onErrorResume(e -> Mono.empty()).block();

        assertThat(exchange.getResponse().getHeaders().getFirst("X-Trace-Id")).isNotBlank();
    }
}
