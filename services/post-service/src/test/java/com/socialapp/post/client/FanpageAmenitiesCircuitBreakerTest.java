package com.socialapp.post.client;

import com.socialapp.common.exception.BadRequestException;
import com.socialapp.common.exception.ServiceUnavailableException;
import feign.FeignException;
import feign.Request;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.common.CompositeCustomizer;
import io.github.resilience4j.common.circuitbreaker.configuration.CircuitBreakerConfigCustomizer;
import io.github.resilience4j.common.timelimiter.configuration.TimeLimiterConfigCustomizer;
import io.github.resilience4j.springboot3.circuitbreaker.autoconfigure.CircuitBreakerProperties;
import io.github.resilience4j.springboot3.timelimiter.autoconfigure.TimeLimiterProperties;
import io.github.resilience4j.timelimiter.TimeLimiterConfig;
import io.github.resilience4j.timelimiter.TimeLimiterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.cloud.circuitbreaker.resilience4j.Resilience4JCircuitBreakerFactory;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.io.ClassPathResource;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FanpageAmenitiesCircuitBreakerTest {

    private static Request dummyRequest() {
        return Request.create(
                Request.HttpMethod.GET,
                "/internal/fanpages/places-by-amenities",
                Collections.emptyMap(),
                null,
                null,
                null
        );
    }

    @Test
    void badRequestDoesNotTripBreakerWhileServerErrorsOpenBreakerAndTimeLimiterExceedsFeignTimeout() throws Exception {
        var loaded = new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml"));
        var propertySources = new MutablePropertySources();
        loaded.forEach(propertySources::addLast);
        var binder = new Binder(ConfigurationPropertySources.from(propertySources));

        CircuitBreakerProperties cbProps = binder.bind("resilience4j.circuitbreaker", CircuitBreakerProperties.class)
                .orElseGet(CircuitBreakerProperties::new);
        TimeLimiterProperties tlProps = binder.bind("resilience4j.timelimiter", TimeLimiterProperties.class)
                .orElseGet(TimeLimiterProperties::new);

        var cbCustomizer = new CompositeCustomizer<CircuitBreakerConfigCustomizer>(List.of());
        Map<String, CircuitBreakerConfig> cbConfigs = new LinkedHashMap<>();
        cbProps.getConfigs().forEach((name, props) ->
                cbConfigs.put(name, cbProps.createCircuitBreakerConfig(name, props, cbCustomizer)));
        CircuitBreakerRegistry cbRegistry = CircuitBreakerRegistry.of(cbConfigs);

        var tlCustomizer = new CompositeCustomizer<TimeLimiterConfigCustomizer>(List.of());
        Map<String, TimeLimiterConfig> tlConfigs = new LinkedHashMap<>();
        tlProps.getConfigs().forEach((name, props) ->
                tlConfigs.put(name, tlProps.createTimeLimiterConfig(name, props, tlCustomizer)));
        TimeLimiterRegistry tlRegistry = TimeLimiterRegistry.of(tlConfigs);

        var factory = new Resilience4JCircuitBreakerFactory(cbRegistry, tlRegistry, null);

        final String cbId = "FanpageAmenitiesClient#getPlacesByAmenities(List)";
        final String groupName = "fanpageAmenitiesClient";

        assertThat(tlRegistry.getConfiguration(groupName))
                .isPresent()
                .get()
                .satisfies(cfg -> assertThat(cfg.getTimeoutDuration()).isEqualTo(Duration.ofSeconds(4)));

        var cb = factory.create(cbId, groupName);
        var fallbackFactory = new FanpageAmenitiesClientFallbackFactory();

        for (int i = 0; i < 6; i++) {
            assertThatThrownBy(() -> cb.run(
                    () -> {
                        throw new FeignException.BadRequest("400 Bad Request", dummyRequest(), null, null);
                    },
                    throwable -> fallbackFactory.create(throwable).getPlacesByAmenities(List.of("unknown-amenity"))
            )).isInstanceOf(BadRequestException.class);
        }

        var runtimeCb = cbRegistry.find(cbId).orElseThrow();
        assertThat(runtimeCb.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(runtimeCb.getMetrics().getNumberOfFailedCalls()).isZero();

        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> cb.run(
                    () -> {
                        throw new FeignException.InternalServerError("500 Server Error", dummyRequest(), null, null);
                    },
                    throwable -> fallbackFactory.create(throwable).getPlacesByAmenities(List.of("wifi"))
            )).isInstanceOf(ServiceUnavailableException.class);
        }

        assertThat(cbRegistry.find(cbId).orElseThrow().getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }
}
