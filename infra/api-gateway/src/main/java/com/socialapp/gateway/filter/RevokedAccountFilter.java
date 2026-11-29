package com.socialapp.gateway.filter;

import com.socialapp.common.security.AccountRevocation;
import com.socialapp.gateway.util.GatewayJsonUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Rejects requests carrying a still-valid access token of an account that an admin has
 * banned (SE214-46). auth-service writes {@link AccountRevocation#key(String)} on ban; this
 * filter runs right after {@link JwtAuthenticationFilter} (which strips client-supplied
 * {@code X-User-Id} headers and sets {@code X-User-Id} only after verifying the JWT) and
 * answers 401 ACCOUNT_DISABLED, so the client's refresh attempt fails too and the session ends.
 *
 * If Redis cannot be reached the request is let through: login and refresh are still
 * blocked by auth-service, so the exposure is bounded by the access-token lifetime.
 */
@Component
public class RevokedAccountFilter implements GlobalFilter, Ordered {

    public static final String ACCOUNT_DISABLED_CODE = "ACCOUNT_DISABLED";
    static final String USER_ID_HEADER = "X-User-Id";

    private static final Logger log = LoggerFactory.getLogger(RevokedAccountFilter.class);
    private static final Duration REDIS_TIMEOUT = Duration.ofMillis(500);
    private static final long FAIL_OPEN_LOG_INTERVAL_MS = 30_000L;

    private final ReactiveStringRedisTemplate redis;
    private final boolean enabled;
    private final AtomicLong lastFailOpenLog = new AtomicLong(Long.MIN_VALUE);

    @Autowired
    public RevokedAccountFilter(ObjectProvider<ReactiveStringRedisTemplate> redisProvider,
                                @Value("${app.security.revoked-account-check.enabled:true}") boolean enabled) {
        this(redisProvider.getIfAvailable(), enabled);
    }

    RevokedAccountFilter(ReactiveStringRedisTemplate redis, boolean enabled) {
        this.redis = redis;
        this.enabled = enabled && redis != null;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String userId = exchange.getRequest().getHeaders().getFirst(USER_ID_HEADER);
        if (!enabled || userId == null || userId.isBlank()) {
            return chain.filter(exchange);
        }
        return redis.hasKey(AccountRevocation.key(userId))
                .timeout(REDIS_TIMEOUT)
                .onErrorResume(ex -> {
                    logFailOpen(ex);
                    return Mono.just(Boolean.FALSE);
                })
                .defaultIfEmpty(Boolean.FALSE)
                .flatMap(revoked -> Boolean.TRUE.equals(revoked)
                        ? rejectDisabled(exchange)
                        : chain.filter(exchange));
    }

    private static Mono<Void> rejectDisabled(ServerWebExchange exchange) {
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(HttpStatus.UNAUTHORIZED);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        try {
            var body = new LinkedHashMap<String, Object>();
            body.put("success", false);
            body.put("code", ACCOUNT_DISABLED_CODE);
            body.put("message", "This account has been disabled");
            body.put("timestamp", Instant.now());
            byte[] bytes = GatewayJsonUtil.mapper().writeValueAsBytes(body);
            response.getHeaders().setContentLength(bytes.length);
            DataBuffer buffer = response.bufferFactory().wrap(bytes);
            return response.writeWith(Mono.just(buffer));
        } catch (Exception e) {
            byte[] fallback = ("{\"success\":false,\"code\":\"" + ACCOUNT_DISABLED_CODE
                    + "\",\"message\":\"This account has been disabled\"}").getBytes(StandardCharsets.UTF_8);
            response.getHeaders().setContentLength(fallback.length);
            return response.writeWith(Mono.just(response.bufferFactory().wrap(fallback)));
        }
    }

    private void logFailOpen(Throwable ex) {
        long now = System.currentTimeMillis();
        long last = lastFailOpenLog.get();
        if (now - last >= FAIL_OPEN_LOG_INTERVAL_MS && lastFailOpenLog.compareAndSet(last, now)) {
            log.warn("Revoked-account check skipped, Redis unavailable: {}", ex.getClass().getSimpleName());
        }
    }

    /** Immediately after JwtAuthenticationFilter (-100), which sets the authenticated X-User-Id header. */
    @Override
    public int getOrder() {
        return -99;
    }
}
