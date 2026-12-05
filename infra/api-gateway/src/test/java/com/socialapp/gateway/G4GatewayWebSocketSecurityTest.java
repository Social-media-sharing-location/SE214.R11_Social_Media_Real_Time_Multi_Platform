package com.socialapp.gateway;

import com.socialapp.common.security.JwtTokenProvider;
import com.socialapp.gateway.config.GatewayConfig;
import com.socialapp.gateway.filter.JwtAuthenticationFilter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.cloud.gateway.config.GatewayProperties;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.handler.predicate.PathRoutePredicateFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * SE214-47 (Issue #87) Gate G4 Gateway WebSocket, Fanpage and Chat security contract tests:
 * verifies JWT authentication, forged header stripping, optional-auth reads, CORS headers,
 * and route exposure rules in api-gateway.
 */
class G4GatewayWebSocketSecurityTest {

    private static final String SECRET = "g4-gate-test-secret-that-is-at-least-256-bits-long-for-hmac-sha256";

    private JwtTokenProvider tokenProvider;
    private JwtAuthenticationFilter filter;
    private GatewayFilterChain chain;

    @BeforeEach
    void setUp() {
        tokenProvider = new JwtTokenProvider(SECRET, 60_000, 60_000);
        filter = new JwtAuthenticationFilter(tokenProvider);
        chain = mock(GatewayFilterChain.class);
        when(chain.filter(any())).thenReturn(Mono.empty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/ws/websocket", "/ws/info", "/ws-notifications/websocket", "/ws-notifications/info"})
    void websocketUpgradeRequiresValidAccessJwtAndRejectsForgedHeadersOrRefreshToken(String wsPath) {
        var unauth = MockServerWebExchange.from(MockServerHttpRequest.get(wsPath).build());
        var forged = MockServerWebExchange.from(MockServerHttpRequest.get(wsPath)
                .header("X-User-Id", "victim-user")
                .header("X-User-Roles", "ADMIN")
                .build());
        String refresh = tokenProvider.generateRefreshToken("alice");
        var refreshHeader = MockServerWebExchange.from(MockServerHttpRequest.get(wsPath)
                .header("Authorization", "Bearer " + refresh)
                .build());
        var refreshQuery = MockServerWebExchange.from(MockServerHttpRequest.get(wsPath + "?token=" + refresh)
                .build());

        for (var ex : List.of(unauth, forged, refreshHeader, refreshQuery)) {
            filter.filter(ex, chain).block();
            assertThat(ex.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
        verify(chain, never()).filter(any());
    }

    @Test
    void websocketUpgradeAcceptsBearerOrQueryAccessTokenAndOverwritesForgedIdentity() {
        String token = tokenProvider.generateAccessToken("alice-g4", List.of("USER"));

        var viaQuery = MockServerWebExchange.from(MockServerHttpRequest.get("/ws/websocket?token=" + token)
                .header("X-User-Id", "forged-admin")
                .header("X-User-Roles", "ADMIN")
                .build());
        filter.filter(viaQuery, chain).block();

        var viaBearer = MockServerWebExchange.from(MockServerHttpRequest.get("/ws/websocket")
                .header("Authorization", "Bearer " + token)
                .header("X-User-Id", "forged-admin")
                .header("X-User-Roles", "ADMIN")
                .build());
        filter.filter(viaBearer, chain).block();

        ArgumentCaptor<ServerWebExchange> forwarded = ArgumentCaptor.forClass(ServerWebExchange.class);
        verify(chain, times(2)).filter(forwarded.capture());
        for (ServerWebExchange exchange : forwarded.getAllValues()) {
            assertThat(exchange.getRequest().getHeaders().getFirst("X-User-Id")).isEqualTo("alice-g4");
            assertThat(exchange.getRequest().getHeaders().getFirst("X-User-Roles")).isEqualTo("USER");
        }
    }

    @Test
    void fanpageAndChatWriteRoutesStrictlyRequireAccessJwtAndForwardFanpageContext() {
        List<MockServerWebExchange> unauthenticatedWrites = List.of(
                MockServerWebExchange.from(MockServerHttpRequest.post("/api/reviews/rev-1/fanpage-reply")
                        .header("X-User-Id", "forged").build()),
                MockServerWebExchange.from(MockServerHttpRequest.put("/api/pages/fp-1/place-profile")
                        .header("X-User-Id", "forged").build()),
                MockServerWebExchange.from(MockServerHttpRequest.post("/api/pages/fp-1/admins")
                        .header("X-User-Id", "forged").build()),
                MockServerWebExchange.from(MockServerHttpRequest.post("/api/pages/fp-1/owner-transfer")
                        .header("X-User-Id", "forged").header("X-User-Roles", "ADMIN").build()),
                MockServerWebExchange.from(MockServerHttpRequest.post("/api/fanpage-verifications")
                        .header("X-User-Id", "forged").build()),
                MockServerWebExchange.from(MockServerHttpRequest.post("/api/pages/fp-1/promotions")
                        .header("X-User-Id", "forged").build()),
                MockServerWebExchange.from(MockServerHttpRequest.patch("/api/pages/fp-1/promotions/p-1")
                        .header("X-User-Id", "forged").build()),
                MockServerWebExchange.from(MockServerHttpRequest.post("/api/pages/fp-1/promotions/p-1/status")
                        .header("X-User-Id", "forged").build()),
                MockServerWebExchange.from(MockServerHttpRequest.delete("/api/pages/fp-1/promotions/p-1")
                        .header("X-User-Id", "forged").build()),
                MockServerWebExchange.from(MockServerHttpRequest.post("/api/chat/requests")
                        .header("X-User-Id", "forged").build()),
                MockServerWebExchange.from(MockServerHttpRequest.post("/api/chat/conversations")
                        .header("X-User-Id", "forged").build())
        );

        for (var ex : unauthenticatedWrites) {
            filter.filter(ex, chain).block();
            assertThat(ex.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
        verify(chain, never()).filter(any());

        String token = tokenProvider.generateAccessToken("owner-g4", List.of("USER"));
        var replyExchange = MockServerWebExchange.from(MockServerHttpRequest.post("/api/reviews/rev-1/fanpage-reply")
                .header("Authorization", "Bearer " + token)
                .header("X-User-Id", "spoofed")
                .header("X-User-Roles", "ADMIN")
                .header("X-Fanpage-Id", "fp-official-1")
                .header("Idempotency-Key", "g4-reply-1")
                .build());
        filter.filter(replyExchange, chain).block();

        ArgumentCaptor<ServerWebExchange> forwarded = ArgumentCaptor.forClass(ServerWebExchange.class);
        verify(chain).filter(forwarded.capture());
        var headers = forwarded.getValue().getRequest().getHeaders();
        assertThat(headers.getFirst("X-User-Id")).isEqualTo("owner-g4");
        assertThat(headers.getFirst("X-User-Roles")).isEqualTo("USER");
        assertThat(headers.getFirst("X-Fanpage-Id")).isEqualTo("fp-official-1");
        assertThat(headers.getFirst("Idempotency-Key")).isEqualTo("g4-reply-1");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/places/place-1/posts",
            "/api/places/place-1/fanpage-profile",
            "/api/places/place-1/promotions",
            "/api/pages/fp-1/place-profile",
            "/api/pages/fp-1/promotions",
            "/api/promotions/promo-1",
            "/api/reviews/rev-1/fanpage-replies",
            "/api/amenities",
            "/api/areas"
    })
    void optionalAuthPublicReadsStripForgedHeadersAndRejectInvalidBearerTokens(String path) {
        var guest = MockServerWebExchange.from(MockServerHttpRequest.get(path)
                .header("X-User-Id", "forged-owner")
                .header("X-User-Roles", "ADMIN")
                .build());
        filter.filter(guest, chain).block();

        ArgumentCaptor<ServerWebExchange> forwarded = ArgumentCaptor.forClass(ServerWebExchange.class);
        verify(chain).filter(forwarded.capture());
        assertThat(forwarded.getValue().getRequest().getHeaders())
                .doesNotContainKeys("X-User-Id", "X-User-Roles");

        var invalidBearer = MockServerWebExchange.from(MockServerHttpRequest.get(path)
                .header("Authorization", "Bearer invalid-token")
                .build());
        filter.filter(invalidBearer, chain).block();
        assertThat(invalidBearer.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void gatewayConfigExposesFanpageAndChatRoutesWithoutInternalRoutesAndBlocksWildcardCors() throws Exception {
        String config;
        try (var in = JwtAuthenticationFilter.class.getResourceAsStream("/application.yml")) {
            assertThat(in).isNotNull();
            config = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }

        assertThat(config)
                .contains("enabled: false")
                .contains("id: chat-service-ws")
                .contains("uri: lb:ws://CHAT-SERVICE")
                .contains("Path=/ws/**")
                .contains("id: chat-service")
                .contains("Path=/api/chat/**")
                .contains("id: fanpage-service")
                .contains("/api/pages/**")
                .contains("/api/fanpage-verifications/**")
                .contains("/api/amenities")
                .contains("/api/areas")
                .contains("/api/places/{id}/fanpage-profile")
                .contains("/api/places/{id}/promotions")
                .contains("/api/promotions/{id}")
                .contains("/api/reviews/**")
                .doesNotContain("/internal/");

        assertThatThrownBy(() -> new GatewayConfig().corsWebFilter("*"))
                .isInstanceOf(IllegalStateException.class);

        var cors = new GatewayConfig().corsWebFilter("http://localhost:3000");
        var preflight = MockServerWebExchange.from(MockServerHttpRequest.options("http://localhost/api/chat/requests")
                .header("Origin", "http://localhost:3000")
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "authorization,content-type,x-fanpage-id,idempotency-key")
                .build());
        cors.filter(preflight, ignored -> Mono.empty()).block();
        assertThat(preflight.getResponse().getStatusCode()).isNotEqualTo(HttpStatus.FORBIDDEN);
        assertThat(preflight.getResponse().getHeaders().getAccessControlAllowMethods()).contains(HttpMethod.POST);
        assertThat(preflight.getResponse().getHeaders().getAccessControlAllowHeaders())
                .anyMatch(h -> h.equalsIgnoreCase("x-fanpage-id"))
                .anyMatch(h -> h.equalsIgnoreCase("idempotency-key"));
    }

    @Test
    void configuredPathPredicatesDoNotMatchInternalRequests() throws Exception {
        var config = new YamlPropertySourceLoader().load("gateway", new ClassPathResource("application.yml"));
        var binder = new Binder(ConfigurationPropertySources.from(config));
        var routes = binder.bind("spring.cloud.gateway", Bindable.of(GatewayProperties.class)).get().getRoutes();
        assertThat(binder.bind("spring.cloud.gateway.discovery.locator.enabled", Boolean.class).get()).isFalse();
        assertThat(routes).isNotEmpty().allSatisfy(route -> assertThat(route.getPredicates())
                .as("route %s has an explicit Path predicate", route.getId())
                .anyMatch(predicate -> predicate.getName().equals("Path")));

        var factory = new PathRoutePredicateFactory();
        var predicates = routes.stream()
                .flatMap(route -> route.getPredicates().stream())
                .filter(predicate -> predicate.getName().equals("Path"))
                .map(predicate -> factory.apply(new PathRoutePredicateFactory.Config()
                        .setPatterns(List.copyOf(predicate.getArgs().values()))))
                .toList();

        var publicRequest = MockServerWebExchange.from(MockServerHttpRequest.get("/api/chat/requests").build());
        assertThat(predicates).anyMatch(predicate -> predicate.test(publicRequest));
        for (String path : List.of("/internal", "/internal/accounts", "/internal/media/asset-1")) {
            var internalRequest = MockServerWebExchange.from(MockServerHttpRequest.get(path).build());
            assertThat(predicates).as("no configured route matches %s", path)
                    .noneMatch(predicate -> predicate.test(internalRequest));
        }
    }
}
