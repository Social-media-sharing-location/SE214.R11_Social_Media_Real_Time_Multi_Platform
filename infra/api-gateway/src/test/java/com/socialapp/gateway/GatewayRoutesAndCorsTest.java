package com.socialapp.gateway;

import com.socialapp.common.security.JwtTokenProvider;
import com.socialapp.gateway.config.GatewayConfig;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.cloud.gateway.config.GatewayProperties;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.cors.reactive.CorsWebFilter;
import reactor.core.publisher.Mono;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GatewayRoutesAndCorsTest {

    @Test
    void authMeRoutePrecedesAuthServiceAndPlaceLifecycleRoutesExist() throws Exception {
        var loaded = new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yml"));
        var env = new StandardEnvironment();
        loaded.forEach(env.getPropertySources()::addLast);
        var gatewayProps = Binder.get(env).bind("spring.cloud.gateway", GatewayProperties.class).get();
        var routes = gatewayProps.getRoutes();

        int authMeIdx = -1;
        int authServiceIdx = -1;
        int placeLifecycleIdx = -1;
        for (int i = 0; i < routes.size(); i++) {
            String id = routes.get(i).getId();
            if ("auth-me".equals(id)) authMeIdx = i;
            if ("auth-service".equals(id)) authServiceIdx = i;
            if ("place-lifecycle".equals(id)) placeLifecycleIdx = i;
        }

        assertThat(authMeIdx).isGreaterThanOrEqualTo(0);
        assertThat(authServiceIdx).isGreaterThan(authMeIdx);
        assertThat(routes.get(authMeIdx).getFilters()).anySatisfy(f -> {
            assertThat(f.getName()).isEqualTo("RequestRateLimiter");
            assertThat(f.getArgs()).containsEntry("redis-rate-limiter.replenishRate", "100");
            assertThat(f.getArgs()).containsEntry("redis-rate-limiter.burstCapacity", "200");
        });
        assertThat(routes.get(authServiceIdx).getFilters()).anySatisfy(f -> {
            assertThat(f.getName()).isEqualTo("RequestRateLimiter");
            assertThat(f.getArgs()).containsEntry("redis-rate-limiter.replenishRate", "5");
            assertThat(f.getArgs()).containsEntry("redis-rate-limiter.burstCapacity", "10");
        });

        assertThat(placeLifecycleIdx).isGreaterThanOrEqualTo(0);
        assertThat(routes.get(placeLifecycleIdx).getUri().toString()).isEqualTo("lb://POST-SERVICE");
        assertThat(routes.get(placeLifecycleIdx).getPredicates())
                .anySatisfy(p -> assertThat(p.getArgs().values())
                        .contains("/api/places/{id}/merge", "/api/places/{id}/relocate"));
    }

    @Test
    void corsFilterAllowsRecommendationOriginHeaderOnPreflight() {
        CorsWebFilter filter = new GatewayConfig().corsWebFilter("https://app.example.test");
        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.method(HttpMethod.OPTIONS, "https://gateway.example.test/api/recommendations/for-you")
                        .header(HttpHeaders.ORIGIN, "https://app.example.test")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "Authorization, X-Recommendation-Origin")
                        .build());

        filter.filter(exchange, ex -> Mono.empty()).block();

        assertThat(exchange.getResponse().getHeaders().getAccessControlAllowOrigin())
                .isEqualTo("https://app.example.test");
        assertThat(exchange.getResponse().getHeaders().getAccessControlAllowHeaders())
                .contains("X-Recommendation-Origin");
    }

    @Test
    void actuatorConfigExposesOnlyHealthAndInfoAndDisablesGatewayEndpoint() throws Exception {
        var loaded = new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yml"));
        var env = new StandardEnvironment();
        loaded.forEach(env.getPropertySources()::addLast);

        assertThat(env.getProperty("management.endpoints.web.exposure.include")).isEqualTo("health,info");
        assertThat(env.getProperty("management.endpoint.gateway.access")).isEqualTo("none");
        assertThat(env.getProperty("management.endpoint.gateway.enabled")).isEqualTo("false");
    }

    @Test
    void gatewayJwtProviderFailsFastOnDefaultOrBlankSecretInCloudFreeAndProd() {
        GatewayConfig config = new GatewayConfig();
        MockEnvironment cloudEnv = new MockEnvironment();
        cloudEnv.setActiveProfiles("cloud-free");

        assertThatThrownBy(() -> config.jwtTokenProvider(
                JwtTokenProvider.KNOWN_DEFAULT_SECRET, 900_000L, 604_800_000L, cloudEnv))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> config.jwtTokenProvider("   ", 900_000L, 604_800_000L, cloudEnv))
                .isInstanceOf(IllegalStateException.class);

        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        assertThatThrownBy(() -> config.jwtTokenProvider(
                JwtTokenProvider.KNOWN_DEFAULT_SECRET, 900_000L, 604_800_000L, prodEnv))
                .isInstanceOf(IllegalStateException.class);

        // Local/default profile still works for local development & tests.
        MockEnvironment localEnv = new MockEnvironment();
        assertThat(config.jwtTokenProvider(
                JwtTokenProvider.KNOWN_DEFAULT_SECRET, 900_000L, 604_800_000L, localEnv)).isNotNull();

        // Strong secret succeeds in cloud-free.
        assertThat(config.jwtTokenProvider(
                "production-strong-secret-at-least-256-bits-long-for-hmac-sha256",
                900_000L, 604_800_000L, cloudEnv)).isNotNull();
    }
}
