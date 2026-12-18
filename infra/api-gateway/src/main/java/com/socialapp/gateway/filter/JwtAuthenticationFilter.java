package com.socialapp.gateway.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.security.JwtTokenProvider;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Validates the JWT on every request that is not explicitly public, then forwards
 * the caller identity downstream via X-User-Id / X-User-Roles headers so that
 * business services never need to parse JWTs themselves.
 */
@Component
public class JwtAuthenticationFilter implements GlobalFilter, Ordered {

    private static final List<String> PUBLIC_PATTERNS = List.of(
            "/api/auth/register",
            "/api/auth/login",
            "/api/auth/refresh",
            "/api/auth/password-reset/request",
            "/api/auth/password-reset/confirm",
            "/actuator/health",
            "/actuator/info",
            "/eureka/**",
            // Aggregated Swagger UI (see application.yml's springdoc.swagger-ui.urls)
            // and the per-service /docs/**/v3/api-docs routes it fetches from.
            "/swagger-ui.html",
            "/swagger-ui/**",
            "/webjars/**",
            "/v3/api-docs/**",
            "/docs/**"
    );

    private static final List<String> WEBSOCKET_QUERY_TOKEN_PATTERNS = List.of(
            "/ws",
            "/ws/**",
            "/ws-notifications",
            "/ws-notifications/**"
    );

    private final JwtTokenProvider jwtTokenProvider;
    private final ObjectMapper objectMapper = com.socialapp.gateway.util.GatewayJsonUtil.mapper();
    private final AntPathMatcher pathMatcher = new AntPathMatcher();

    public JwtAuthenticationFilter(JwtTokenProvider jwtTokenProvider) {
        this.jwtTokenProvider = jwtTokenProvider;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        // Identity headers are a private gateway-to-service contract. Remove any values
        // supplied by clients before either the public-route bypass or JWT validation.
        ServerHttpRequest request = exchange.getRequest().mutate()
                .headers(headers -> {
                    headers.remove("X-User-Id");
                    headers.remove("X-User-Roles");
                })
                .build();
        exchange = exchange.mutate().request(request).build();
        String path = request.getURI().getPath();

        if (isPublic(path) || HttpMethod.OPTIONS.equals(request.getMethod())) {
            return chain.filter(exchange);
        }

        // ?token= query parameter is permitted strictly on WebSocket upgrade/SockJS routes.
        // Reject it on REST endpoints so access tokens never leak via URLs/logs/referers.
        if (!isWebSocketPath(path) && request.getQueryParams().containsKey("token")) {
            return unauthorized(exchange);
        }

        boolean placeRead = HttpMethod.GET.equals(request.getMethod())
                && ("/api/places".equals(path)
                        || "/api/areas".equals(path)
                        || "/api/amenities".equals(path)
                        || pathMatcher.match("/api/places/{id}", path)
                        || pathMatcher.match("/api/places/{id}/rating", path)
                        || pathMatcher.match("/api/places/{id}/attributes", path)
                        || pathMatcher.match("/api/places/{id}/posts", path)
                        || pathMatcher.match("/api/places/{id}/fanpage-profile", path)
                        || pathMatcher.match("/api/places/{id}/promotions", path)
                        || pathMatcher.match("/api/pages/{id}/place-profile", path)
                        || pathMatcher.match("/api/pages/{id}/promotions", path)
                        || pathMatcher.match("/api/promotions/{id}", path)
                        || pathMatcher.match("/api/reviews/{id}/rating-summary", path)
                        || pathMatcher.match("/api/reviews/{id}/fanpage-replies", path));
        boolean postRead = HttpMethod.GET.equals(request.getMethod())
                && pathMatcher.match("/api/posts/{id}", path)
                && !List.of("/api/posts/search", "/api/posts/batch").contains(path);
        boolean mediaContentRead = HttpMethod.GET.equals(request.getMethod())
                && pathMatcher.match("/api/media/{id}/content/{filename}", path);
        boolean optionalRead = placeRead || postRead || mediaContentRead;
        if (optionalRead && !request.getHeaders().containsKey(HttpHeaders.AUTHORIZATION)) {
            return chain.filter(exchange);
        }

        // Optional reads use the header only, not the WS query-token fallback.
        String token = optionalRead ? bearerToken(request) : resolveToken(request, path);
        if (token == null || !jwtTokenProvider.validateAccessToken(token)) {
            return unauthorized(exchange);
        }

        String userId = jwtTokenProvider.getUserId(token);
        List<String> roles = jwtTokenProvider.getRoles(token);
        String rolesHeader = roles == null ? "" : String.join(",", roles);

        ServerHttpRequest mutatedRequest = request.mutate()
                .headers(headers -> {
                    headers.set("X-User-Id", userId);
                    headers.set("X-User-Roles", rolesHeader);
                })
                .build();

        return chain.filter(exchange.mutate().request(mutatedRequest).build());
    }

    private boolean isPublic(String path) {
        return PUBLIC_PATTERNS.stream().anyMatch(pattern -> pathMatcher.match(pattern, path));
    }

    private boolean isWebSocketPath(String path) {
        return WEBSOCKET_QUERY_TOKEN_PATTERNS.stream().anyMatch(pattern -> pathMatcher.match(pattern, path));
    }

    private String bearerToken(ServerHttpRequest request) {
        String header = request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        return header != null && header.startsWith("Bearer ") ? header.substring(7) : null;
    }

    private String resolveToken(ServerHttpRequest request, String path) {
        String bearer = bearerToken(request);
        if (bearer != null) return bearer;
        if (!isWebSocketPath(path)) {
            return null;
        }
        // WebSocket clients (browser STOMP/SockJS) cannot always set custom headers on
        // the upgrade request, so allow the token as a query parameter on WS routes only.
        List<String> tokenParam = request.getQueryParams().get("token");
        if (tokenParam != null && !tokenParam.isEmpty()) {
            return tokenParam.get(0);
        }
        return null;
    }

    private Mono<Void> unauthorized(ServerWebExchange exchange) {
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(HttpStatus.UNAUTHORIZED);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        try {
            byte[] bytes = objectMapper.writeValueAsBytes(ApiResponse.error("Missing or invalid access token"));
            response.getHeaders().setContentLength(bytes.length);
            DataBuffer buffer = response.bufferFactory().wrap(bytes);
            return response.writeWith(Mono.just(buffer));
        } catch (Exception e) {
            byte[] fallback = "{\"success\":false,\"message\":\"Unauthorized\"}".getBytes(StandardCharsets.UTF_8);
            response.getHeaders().setContentLength(fallback.length);
            return response.writeWith(Mono.just(response.bufferFactory().wrap(fallback)));
        }
    }

    @Override
    public int getOrder() {
        return -100;
    }
}
