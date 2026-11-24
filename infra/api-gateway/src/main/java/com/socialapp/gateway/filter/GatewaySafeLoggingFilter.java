package com.socialapp.gateway.filter;

import com.socialapp.gateway.config.TrustedProxyClientIpResolver;
import io.micrometer.tracing.Tracer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * Access and error logging filter for API Gateway.
 * Emits trace ID, client IP, route, status, and duration.
 * Strictly adheres to security rules: NEVER logs Authorization headers,
 * tokens, OTPs, passwords, or PII.
 */
@Component
public class GatewaySafeLoggingFilter implements GlobalFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(GatewaySafeLoggingFilter.class);

    private final TrustedProxyClientIpResolver ipResolver;
    private final Tracer tracer;

    public GatewaySafeLoggingFilter(
            @Value("${app.security.trusted-proxies:127.0.0.1,::1}") String trustedProxies,
            ObjectProvider<Tracer> tracerProvider) {
        this.ipResolver = new TrustedProxyClientIpResolver(trustedProxies);
        this.tracer = tracerProvider.getIfAvailable();
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        long startTime = System.currentTimeMillis();
        ServerHttpRequest request = exchange.getRequest();
        String method = request.getMethod() != null ? request.getMethod().name() : "UNKNOWN";
        String path = request.getURI().getPath();
        String clientIp = ipResolver.resolve(request);

        String traceId = resolveTraceId(request);

        // Store traceId in exchange attributes for error handler and downstream filters
        exchange.getAttributes().put("GATEWAY_TRACE_ID", traceId);

        // Add traceId to response header for client/operator traceability
        if (!exchange.getResponse().getHeaders().containsKey("X-Trace-Id")) {
            exchange.getResponse().getHeaders().set("X-Trace-Id", traceId);
        }
        exchange.getResponse().beforeCommit(() -> {
            if (!exchange.getResponse().getHeaders().containsKey("X-Trace-Id")) {
                exchange.getResponse().getHeaders().set("X-Trace-Id", traceId);
            }
            return Mono.empty();
        });

        return chain.filter(exchange)
                .doFinally(signalType -> {
                    long duration = System.currentTimeMillis() - startTime;
                    int status;
                    if (exchange.getResponse().getStatusCode() != null) {
                        status = exchange.getResponse().getStatusCode().value();
                    } else if (reactor.core.publisher.SignalType.ON_ERROR.equals(signalType)) {
                        status = 503;
                    } else {
                        status = 200;
                    }

                    // Log safely: strictly NO authorization headers, NO cookies, NO token/password in logs
                    if (status >= 500) {
                        log.error("[GATEWAY_ERROR] traceId={}, ip={}, method={}, path={}, status={}, durationMs={}",
                                traceId, clientIp, method, path, status, duration);
                    } else if (status == 429) {
                        log.warn("[RATE_LIMIT_EXCEEDED] traceId={}, ip={}, method={}, path={}, status=429, durationMs={}",
                                traceId, clientIp, method, path, duration);
                    } else {
                        log.info("[GATEWAY_REQUEST] traceId={}, ip={}, method={}, path={}, status={}, durationMs={}",
                                traceId, clientIp, method, path, status, duration);
                    }
                });
    }

    private String resolveTraceId(ServerHttpRequest request) {
        if (tracer != null && tracer.currentSpan() != null && tracer.currentSpan().context() != null) {
            String id = tracer.currentSpan().context().traceId();
            if (id != null && !id.isBlank()) {
                return id;
            }
        }
        String traceparent = request.getHeaders().getFirst("traceparent");
        if (traceparent != null && traceparent.startsWith("00-") && traceparent.length() >= 35) {
            return traceparent.substring(3, 35);
        }
        String b3 = request.getHeaders().getFirst("X-B3-TraceId");
        if (b3 != null && !b3.isBlank()) {
            return b3;
        }
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    @Override
    public int getOrder() {
        // Runs before JwtAuthenticationFilter (-100) so that 401s also get X-Trace-Id and safe logging
        return -200;
    }
}
