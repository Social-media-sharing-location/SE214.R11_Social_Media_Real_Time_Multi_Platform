package com.socialapp.gateway.filter;

import com.socialapp.common.security.JwtTokenProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JwtAuthenticationFilterTest {

    private static final String SECRET = "test-secret-that-is-at-least-256-bits-long-for-hmac-sha-256";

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

    @Test
    void stripsClientIdentityHeadersBeforePublicRouteBypass() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/auth/login")
                        .header("X-User-Id", "admin")
                        .header("X-User-Roles", "ADMIN")
                        .build());

        filter.filter(exchange, chain).block();

        org.mockito.ArgumentCaptor<ServerWebExchange> forwarded = org.mockito.ArgumentCaptor.forClass(ServerWebExchange.class);
        verify(chain).filter(forwarded.capture());
        assertThat(forwarded.getValue().getRequest().getHeaders().getFirst("X-User-Id")).isNull();
        assertThat(forwarded.getValue().getRequest().getHeaders().getFirst("X-User-Roles")).isNull();
    }

    @Test
    void authenticatesAndForwardsReviewPatchWithValidJwt() {
        String token = tokenProvider.generateAccessToken("author-123", List.of("USER"));
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.patch("/api/reviews/rev-456")
                        .header("Authorization", "Bearer " + token)
                        .build());

        filter.filter(exchange, chain).block();

        org.mockito.ArgumentCaptor<ServerWebExchange> forwarded = org.mockito.ArgumentCaptor.forClass(ServerWebExchange.class);
        verify(chain).filter(forwarded.capture());
        assertThat(forwarded.getValue().getRequest().getHeaders().getFirst("X-User-Id")).isEqualTo("author-123");
        assertThat(forwarded.getValue().getRequest().getHeaders().getFirst("X-User-Roles")).isEqualTo("USER");
    }

    @Test
    void overwritesClientIdentityWithValidatedAccessTokenClaims() {
        String token = tokenProvider.generateAccessToken("alice", List.of("USER"));
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/users/me")
                        .header("Authorization", "Bearer " + token)
                        .header("X-User-Id", "admin")
                        .header("X-User-Roles", "ADMIN")
                        .build());

        filter.filter(exchange, chain).block();

        org.mockito.ArgumentCaptor<ServerWebExchange> forwarded = org.mockito.ArgumentCaptor.forClass(ServerWebExchange.class);
        verify(chain).filter(forwarded.capture());
        assertThat(forwarded.getValue().getRequest().getHeaders().getFirst("X-User-Id")).isEqualTo("alice");
        assertThat(forwarded.getValue().getRequest().getHeaders().getFirst("X-User-Roles")).isEqualTo("USER");
    }

    @Test
    void rejectsRefreshTokensForProtectedRoutes() {
        String refresh = tokenProvider.generateRefreshToken("alice");
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/users/me").header("Authorization", "Bearer " + refresh).build());

        filter.filter(exchange, chain).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        verify(chain, never()).filter(any());
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"/api/auth/password-reset/request","/api/auth/password-reset/confirm"})
    void passwordResetCanBeCalledWithoutJwt(String path) {
        var exchange=MockServerWebExchange.from(MockServerHttpRequest.post(path).build());
        filter.filter(exchange,chain).block();
        verify(chain).filter(any());
        assertThat(exchange.getResponse().getStatusCode()).isNotEqualTo(HttpStatus.UNAUTHORIZED);
    }


    @Test
    void permitsGuestPlaceDetailWithoutForwardingIdentityHeaders() {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/places/branch-a")
                .header("X-User-Id", "admin").header("X-User-Roles", "ADMIN").build());
        filter.filter(exchange, chain).block();
        var forwarded = org.mockito.ArgumentCaptor.forClass(ServerWebExchange.class);
        verify(chain).filter(forwarded.capture());
        assertThat(forwarded.getValue().getRequest().getHeaders()).doesNotContainKeys("X-User-Id", "X-User-Roles");
    }

    @Test
    void permitsGuestPlaceListWithoutForwardingIdentityHeaders() {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/places")
                .header("X-User-Id", "admin").header("X-User-Roles", "ADMIN").build());
        filter.filter(exchange, chain).block();
        var forwarded = org.mockito.ArgumentCaptor.forClass(ServerWebExchange.class);
        verify(chain).filter(forwarded.capture());
        assertThat(forwarded.getValue().getRequest().getHeaders()).doesNotContainKeys("X-User-Id", "X-User-Roles");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"/api/places/branch-a/rating", "/api/reviews/review-1/rating-summary"})
    void permitsGuestRatingReadsWithoutForwardingIdentityHeaders(String path) {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get(path).header("X-User-Id", "admin").build());
        filter.filter(exchange, chain).block();
        var forwarded = org.mockito.ArgumentCaptor.forClass(ServerWebExchange.class);
        verify(chain).filter(forwarded.capture());
        assertThat(forwarded.getValue().getRequest().getHeaders()).doesNotContainKeys("X-User-Id", "X-User-Roles");
    }

    @Test
    void communityRatingWriteRequiresAuthentication() {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.put("/api/reviews/review-1/community-rating").build());
        filter.filter(exchange, chain).block();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        verify(chain, never()).filter(any());
    }

    @Test
    void permitsGuestPlacePostListWithoutForwardingIdentityHeaders() {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/places/branch-a/posts")
                .header("X-User-Id", "friend").build());
        filter.filter(exchange, chain).block();
        var forwarded = org.mockito.ArgumentCaptor.forClass(ServerWebExchange.class);
        verify(chain).filter(forwarded.capture());
        assertThat(forwarded.getValue().getRequest().getHeaders()).doesNotContainKeys("X-User-Id", "X-User-Roles");
    }

    @Test
    void validatesAuthorizationWhenPresentOnPlaceDetail() {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/places/branch-a")
                .header("Authorization", "Bearer " + tokenProvider.generateRefreshToken("alice")).build());
        filter.filter(exchange, chain).block();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        verify(chain, never()).filter(any());
    }

    @Test
    void rejectsInvalidOptionalAuthorizationOnPlaceList() {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/places")
                .header("Authorization", "Bearer invalid").build());
        filter.filter(exchange, chain).block();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        verify(chain, never()).filter(any());
    }

    @Test
    void optionalAuthDoesNotApplyToPlaceWritesOrChildRoutes() {
        var write = MockServerWebExchange.from(MockServerHttpRequest.patch("/api/places/branch-a").build());
        var child = MockServerWebExchange.from(MockServerHttpRequest.get("/api/places/branch-a/unknown").build());
        filter.filter(write, chain).block();
        filter.filter(child, chain).block();
        assertThat(write.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(child.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        verify(chain, never()).filter(any());
    }
    @Test
    void anonymousRequestsCannotUseInternalMetadataExceptionThroughGateway() {
        var exchange=MockServerWebExchange.from(MockServerHttpRequest.get("/api/media/media-1").header("X-User-Id","alice").build());
        filter.filter(exchange,chain).block();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        verify(chain,never()).filter(any());
    }

    @Test
    void mediaContentReadSupportsOptionalAuthAndStripsForgedHeaders() {
        var guest = MockServerWebExchange.from(MockServerHttpRequest.get("/api/media/media-1/content/media.jpg")
                .header("X-User-Id", "alice")
                .header("X-User-Roles", "ADMIN")
                .build());
        filter.filter(guest, chain).block();
        var forwarded = org.mockito.ArgumentCaptor.forClass(ServerWebExchange.class);
        verify(chain).filter(forwarded.capture());
        assertThat(forwarded.getValue().getRequest().getHeaders()).doesNotContainKeys("X-User-Id", "X-User-Roles");

        var invalid = MockServerWebExchange.from(MockServerHttpRequest.get("/api/media/media-1/content/media.jpg")
                .header("Authorization", "Bearer invalid-token")
                .build());
        filter.filter(invalid, chain).block();
        assertThat(invalid.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        String token = tokenProvider.generateAccessToken("alice", List.of("USER"));
        var auth = MockServerWebExchange.from(MockServerHttpRequest.get("/api/media/media-1/content/media.jpg")
                .header("Authorization", "Bearer " + token)
                .header("X-User-Id", "forged")
                .build());
        filter.filter(auth, chain).block();
        var authForwarded = org.mockito.ArgumentCaptor.forClass(ServerWebExchange.class);
        verify(chain, org.mockito.Mockito.times(2)).filter(authForwarded.capture());
        assertThat(authForwarded.getValue().getRequest().getHeaders().getFirst("X-User-Id")).isEqualTo("alice");
    }


    @Test
    void guestPostDetailStripsForgedIdentity() {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/posts/post-1")
                .header("X-User-Id", "author").header("X-User-Roles", "ADMIN").build());
        filter.filter(exchange, chain).block();
        var forwarded = org.mockito.ArgumentCaptor.forClass(ServerWebExchange.class);
        verify(chain).filter(forwarded.capture());
        assertThat(forwarded.getValue().getRequest().getHeaders()).doesNotContainKeys("X-User-Id", "X-User-Roles");
    }

    @Test
    void postDetailValidatesOptionalTokenInsteadOfIgnoringInvalidHeader() {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/posts/post-1")
                .header("Authorization", "Bearer " + tokenProvider.generateRefreshToken("author")).build());
        filter.filter(exchange, chain).block();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        verify(chain, never()).filter(any());
    }

    @Test
    void postWritesBatchAndSearchStillRequireAuthentication() {
        var write = MockServerWebExchange.from(MockServerHttpRequest.post("/api/posts/post-1").build());
        var batch = MockServerWebExchange.from(MockServerHttpRequest.get("/api/posts/batch").build());
        var search = MockServerWebExchange.from(MockServerHttpRequest.get("/api/posts/search").build());
        filter.filter(write, chain).block();
        filter.filter(batch, chain).block();
        filter.filter(search, chain).block();
        assertThat(write.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(batch.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(search.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        verify(chain, never()).filter(any());
    }

    @Test
    void corsPreflightAcceptsIdempotencyKeyFromConfiguredOrigin() {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.options("http://localhost/api/posts")
                .header("Origin", "http://localhost:3000")
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "authorization,content-type,idempotency-key").build());
        new com.socialapp.gateway.config.GatewayConfig().corsWebFilter("http://localhost:3000")
                .filter(exchange, ignored -> Mono.empty()).block();
        assertThat(exchange.getResponse().getHeaders().getAccessControlAllowHeaders())
                .anyMatch(value -> value.equalsIgnoreCase("idempotency-key"));
        assertThat(exchange.getResponse().getStatusCode()).isNotEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void unauthorizedResponseReturnsIso8601TimestampInApiResponse() throws Exception {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.post("/api/posts").build());
        filter.filter(exchange, chain).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(exchange.getResponse().getHeaders().getContentLength()).isGreaterThan(0);

        String body = exchange.getResponse().getBodyAsString().block();
        assertThat(body).isNotBlank();

        com.fasterxml.jackson.databind.JsonNode json = new com.fasterxml.jackson.databind.ObjectMapper().readTree(body);
        assertThat(json.get("success").asBoolean()).isFalse();
        assertThat(json.get("message").asText()).isEqualTo("Missing or invalid access token");
        assertThat(json.has("timestamp")).isTrue();
        assertThat(json.get("timestamp").isTextual()).isTrue();
        assertThat(json.get("timestamp").asText()).contains("T");
    }

    @Test
    void corsPreflightAllowsSharePatchWithIdempotencyKey() {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.options("http://localhost/api/shares/share-10")
                .header("Origin", "http://localhost:3000")
                .header("Access-Control-Request-Method", "PATCH")
                .header("Access-Control-Request-Headers", "authorization,content-type,idempotency-key").build());
        new com.socialapp.gateway.config.GatewayConfig().corsWebFilter("http://localhost:3000")
                .filter(exchange, ignored -> Mono.empty()).block();
        assertThat(exchange.getResponse().getHeaders().getAccessControlAllowMethods()).contains(org.springframework.http.HttpMethod.PATCH);
        assertThat(exchange.getResponse().getHeaders().getAccessControlAllowHeaders())
                .anyMatch(value -> value.equalsIgnoreCase("idempotency-key"));
        assertThat(exchange.getResponse().getStatusCode()).isNotEqualTo(HttpStatus.FORBIDDEN);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {
            "/api/areas",
            "/api/amenities",
            "/api/places/place-x/fanpage-profile",
            "/api/pages/fp-1/place-profile",
            "/api/reviews/rev-1/fanpage-replies"
    })
    void permitsGuestReadForFanpageProfilesAmenitiesAndReviewRepliesWhileStrippingForgedHeaders(String path) {
        var guest = MockServerWebExchange.from(MockServerHttpRequest.get(path)
                .header("X-User-Id", "admin").header("X-User-Roles", "ADMIN").build());
        filter.filter(guest, chain).block();
        var forwarded = org.mockito.ArgumentCaptor.forClass(ServerWebExchange.class);
        verify(chain).filter(forwarded.capture());
        assertThat(forwarded.getValue().getRequest().getHeaders()).doesNotContainKeys("X-User-Id", "X-User-Roles");

        var invalidToken = MockServerWebExchange.from(MockServerHttpRequest.get(path)
                .header("Authorization", "Bearer invalid-token").build());
        filter.filter(invalidToken, chain).block();
        assertThat(invalidToken.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void nonGetRequestsToAreasStrictlyRequireJwt() {
        var postAreas = MockServerWebExchange.from(MockServerHttpRequest.post("/api/areas")
                .header("X-User-Id", "admin").header("X-User-Roles", "ADMIN").build());
        filter.filter(postAreas, chain).block();
        assertThat(postAreas.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        verify(chain, never()).filter(any());
    }

    @Test
    void fanpageReplyProfileWriteAndAdminManagementRoutesStrictlyRequireJwt() {
        var replyPost = MockServerWebExchange.from(MockServerHttpRequest.post("/api/reviews/rev-1/fanpage-reply")
                .header("X-User-Id", "forged").build());
        var profilePut = MockServerWebExchange.from(MockServerHttpRequest.put("/api/pages/fp-1/place-profile")
                .header("X-User-Id", "forged").build());
        var adminsList = MockServerWebExchange.from(MockServerHttpRequest.get("/api/pages/fp-1/admins")
                .header("X-User-Id", "forged").build());
        var adminAdd = MockServerWebExchange.from(MockServerHttpRequest.post("/api/pages/fp-1/admins")
                .header("X-User-Id", "forged").build());
        var adminRemove = MockServerWebExchange.from(MockServerHttpRequest.delete("/api/pages/fp-1/admins/u-1")
                .header("X-User-Id", "forged").build());
        var ownerTransfer = MockServerWebExchange.from(MockServerHttpRequest.post("/api/pages/fp-1/owner-transfer")
                .header("X-User-Id", "admin").header("X-User-Roles", "ADMIN").build());

        for (var ex : List.of(replyPost, profilePut, adminsList, adminAdd, adminRemove, ownerTransfer)) {
            filter.filter(ex, chain).block();
            assertThat(ex.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
        verify(chain, never()).filter(any());

        String token = tokenProvider.generateAccessToken("alice", List.of("USER"));
        var authReply = MockServerWebExchange.from(MockServerHttpRequest.post("/api/reviews/rev-1/fanpage-reply")
                .header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", "reply-k1")
                .header("X-Fanpage-Id", "fp-1")
                .build());
        filter.filter(authReply, chain).block();
        var forwarded = org.mockito.ArgumentCaptor.forClass(ServerWebExchange.class);
        verify(chain).filter(forwarded.capture());
        assertThat(forwarded.getValue().getRequest().getHeaders().getFirst("X-User-Id")).isEqualTo("alice");
        assertThat(forwarded.getValue().getRequest().getHeaders().getFirst("X-Fanpage-Id")).isEqualTo("fp-1");
        assertThat(forwarded.getValue().getRequest().getHeaders().getFirst("Idempotency-Key")).isEqualTo("reply-k1");
    }

    @Test
    void corsPreflightAllowsFanpageHeaderAndIdempotencyKey() {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.options("http://localhost/api/reviews/rev-1/fanpage-reply")
                .header("Origin", "http://localhost:3000")
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "authorization,content-type,idempotency-key,x-fanpage-id").build());
        new com.socialapp.gateway.config.GatewayConfig().corsWebFilter("http://localhost:3000")
                .filter(exchange, ignored -> Mono.empty()).block();
        assertThat(exchange.getResponse().getHeaders().getAccessControlAllowHeaders())
                .anyMatch(value -> value.equalsIgnoreCase("x-fanpage-id"));
        assertThat(exchange.getResponse().getStatusCode()).isNotEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void placeAttributesRouteAndOptionalAuthSupportGuestAndAuthenticatedReads() throws Exception {
        String config;
        try (var in = JwtAuthenticationFilter.class.getResourceAsStream("/application.yml")) {
            assertThat(in).isNotNull();
            config = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        assertThat(config).contains("/api/places/{id}/attributes");

        var guest = MockServerWebExchange.from(MockServerHttpRequest.get("/api/places/place-25/attributes?expanded=true")
                .header("X-User-Id", "forged")
                .header("X-User-Roles", "ADMIN")
                .build());
        filter.filter(guest, chain).block();
        var guestForwarded = org.mockito.ArgumentCaptor.forClass(ServerWebExchange.class);
        verify(chain).filter(guestForwarded.capture());
        assertThat(guestForwarded.getValue().getRequest().getHeaders()).doesNotContainKeys("X-User-Id", "X-User-Roles");

        String token = tokenProvider.generateAccessToken("alice", List.of("USER"));
        var authenticated = MockServerWebExchange.from(MockServerHttpRequest.get("/api/places/place-25/attributes?expanded=false")
                .header("Authorization", "Bearer " + token)
                .header("X-User-Id", "forged")
                .build());
        filter.filter(authenticated, chain).block();
        var authForwarded = org.mockito.ArgumentCaptor.forClass(ServerWebExchange.class);
        verify(chain, org.mockito.Mockito.times(2)).filter(authForwarded.capture());
        assertThat(authForwarded.getValue().getRequest().getHeaders().getFirst("X-User-Id")).isEqualTo("alice");
        assertThat(authForwarded.getValue().getRequest().getHeaders().getFirst("X-User-Roles")).isEqualTo("USER");

        var invalid = MockServerWebExchange.from(MockServerHttpRequest.get("/api/places/place-25/attributes")
                .header("Authorization", "Bearer invalid-token")
                .build());
        var mutate = MockServerWebExchange.from(MockServerHttpRequest.post("/api/places/place-25/attributes").build());
        filter.filter(invalid, chain).block();
        filter.filter(mutate, chain).block();
        assertThat(invalid.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(mutate.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void corsPreflightAllowsFanpageHeaderOnChatRequestsAndConversations() {
        var cors = new com.socialapp.gateway.config.GatewayConfig().corsWebFilter("http://localhost:3000");

        var postReq = MockServerWebExchange.from(MockServerHttpRequest.options("http://localhost/api/chat/requests")
                .header("Origin", "http://localhost:3000")
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "authorization,content-type,x-fanpage-id").build());
        cors.filter(postReq, ignored -> Mono.empty()).block();
        assertThat(postReq.getResponse().getHeaders().getAccessControlAllowHeaders())
                .anyMatch(value -> value.equalsIgnoreCase("x-fanpage-id"));
        assertThat(postReq.getResponse().getStatusCode()).isNotEqualTo(HttpStatus.FORBIDDEN);

        var getConvs = MockServerWebExchange.from(MockServerHttpRequest.options("http://localhost/api/chat/conversations")
                .header("Origin", "http://localhost:3000")
                .header("Access-Control-Request-Method", "GET")
                .header("Access-Control-Request-Headers", "authorization,x-fanpage-id").build());
        cors.filter(getConvs, ignored -> Mono.empty()).block();
        assertThat(getConvs.getResponse().getHeaders().getAccessControlAllowHeaders())
                .anyMatch(value -> value.equalsIgnoreCase("x-fanpage-id"));
        assertThat(getConvs.getResponse().getStatusCode()).isNotEqualTo(HttpStatus.FORBIDDEN);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {
            "/api/places/place-1/promotions",
            "/api/pages/fp-1/promotions",
            "/api/promotions/promo-1"
    })
    void promotionReadsSupportOptionalAuthAndStripForgedHeaders(String path) {
        var guest = MockServerWebExchange.from(MockServerHttpRequest.get(path)
                .header("X-User-Id", "forged")
                .header("X-User-Roles", "ADMIN")
                .build());
        filter.filter(guest, chain).block();
        var forwarded = org.mockito.ArgumentCaptor.forClass(ServerWebExchange.class);
        verify(chain).filter(forwarded.capture());
        assertThat(forwarded.getValue().getRequest().getHeaders()).doesNotContainKeys("X-User-Id", "X-User-Roles");

        var invalid = MockServerWebExchange.from(MockServerHttpRequest.get(path)
                .header("Authorization", "Bearer invalid-token")
                .build());
        filter.filter(invalid, chain).block();
        assertThat(invalid.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void promotionMutationsRequireValidJwt() {
        for (var ex : List.of(
                MockServerWebExchange.from(MockServerHttpRequest.post("/api/pages/fp-1/promotions").header("X-User-Id", "forged").build()),
                MockServerWebExchange.from(MockServerHttpRequest.patch("/api/pages/fp-1/promotions/p-1").header("X-User-Id", "forged").build()),
                MockServerWebExchange.from(MockServerHttpRequest.post("/api/pages/fp-1/promotions/p-1/status").header("X-User-Id", "forged").build()),
                MockServerWebExchange.from(MockServerHttpRequest.delete("/api/pages/fp-1/promotions/p-1").header("X-User-Id", "forged").build())
        )) {
            filter.filter(ex, chain).block();
            assertThat(ex.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
        verify(chain, never()).filter(any());
    }

    @Test
    void actuatorOnlyPermitsHealthAndInfoPubliclyAndBlocksGatewayAndPrometheus() {
        for (String publicActuator : List.of("/actuator/health", "/actuator/info")) {
            var ex = MockServerWebExchange.from(MockServerHttpRequest.get(publicActuator)
                    .header("X-User-Id", "forged")
                    .header("X-User-Roles", "ADMIN")
                    .build());
            filter.filter(ex, chain).block();
            assertThat(ex.getResponse().getStatusCode()).isNotEqualTo(HttpStatus.UNAUTHORIZED);
        }
        verify(chain, org.mockito.Mockito.times(2)).filter(any());

        for (String blockedActuator : List.of(
                "/actuator/gateway/routes",
                "/actuator/gateway/refresh",
                "/actuator/prometheus",
                "/actuator/env")) {
            var ex = MockServerWebExchange.from(MockServerHttpRequest.get(blockedActuator).build());
            filter.filter(ex, chain).block();
            assertThat(ex.getResponse().getStatusCode()).as("path=%s", blockedActuator).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
        verify(chain, org.mockito.Mockito.times(2)).filter(any());
    }

    @Test
    void rejectsQueryTokenOnRestEndpointsEvenWithValidAccessJwt() {
        String validToken = tokenProvider.generateAccessToken("alice", List.of("USER"));
        for (String path : List.of(
                "/api/users/me?token=" + validToken,
                "/api/posts?token=" + validToken,
                "/api/places?token=" + validToken,
                "/api/media/m-1/content/media.jpg?token=" + validToken)) {
            var ex = MockServerWebExchange.from(MockServerHttpRequest.get(path).build());
            filter.filter(ex, chain).block();
            assertThat(ex.getResponse().getStatusCode()).as("path=%s", path).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
        verify(chain, never()).filter(any());
    }

    @Test
    void stillAllowsQueryTokenOnWebSocketRoutes() {
        String validToken = tokenProvider.generateAccessToken("alice", List.of("USER"));
        for (String wsPath : List.of(
                "/ws/websocket?token=" + validToken,
                "/ws-notifications/websocket?token=" + validToken)) {
            var ex = MockServerWebExchange.from(MockServerHttpRequest.get(wsPath).build());
            filter.filter(ex, chain).block();
            assertThat(ex.getResponse().getStatusCode()).isNotEqualTo(HttpStatus.UNAUTHORIZED);
        }
        verify(chain, org.mockito.Mockito.times(2)).filter(any());
    }
}
