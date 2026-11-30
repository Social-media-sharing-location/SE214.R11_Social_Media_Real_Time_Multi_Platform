package com.socialapp.post.client;

import com.socialapp.common.exception.BadRequestException;
import com.socialapp.common.exception.ServiceUnavailableException;
import feign.FeignException;
import feign.Request;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletionException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FanpageAmenitiesClientFallbackFactoryTest {

    private final FanpageAmenitiesClientFallbackFactory factory = new FanpageAmenitiesClientFallbackFactory();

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
    void rethrowsDirectBadRequestException() {
        var client = factory.create(new BadRequestException("custom bad request"));
        assertThatThrownBy(() -> client.getPlacesByAmenities(List.of("unknown")))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("custom bad request");
    }

    @Test
    void translatesDirectFeignBadRequestToBadRequestException() {
        var feignBadRequest = new FeignException.BadRequest("400 Bad Request", dummyRequest(), null, null);
        var client = factory.create(feignBadRequest);
        assertThatThrownBy(() -> client.getPlacesByAmenities(List.of("unknown")))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Unsupported amenity ID");
    }

    @Test
    void unwrapsWrappedFeignBadRequestUpToDepthFive() {
        Throwable wrapped = new FeignException.BadRequest("400 Bad Request", dummyRequest(), null, null);
        for (int i = 0; i < 4; i++) {
            wrapped = new RuntimeException("layer-" + i, wrapped);
        }
        wrapped = new CompletionException(wrapped);
        var client = factory.create(wrapped);
        assertThatThrownBy(() -> client.getPlacesByAmenities(List.of("unknown")))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Unsupported amenity ID");
    }

    @Test
    void translatesServerAndTimeoutErrorsToServiceUnavailable() {
        var serverErr = new FeignException.InternalServerError("500 Server Error", dummyRequest(), null, null);
        assertThatThrownBy(() -> factory.create(serverErr).getPlacesByAmenities(List.of("wifi")))
                .isInstanceOf(ServiceUnavailableException.class)
                .hasMessage("Amenity filter service is temporarily unavailable");

        var timeoutErr = new RuntimeException("connect timed out");
        assertThatThrownBy(() -> factory.create(timeoutErr).getPlacesByAmenities(List.of("wifi")))
                .isInstanceOf(ServiceUnavailableException.class)
                .hasMessage("Amenity filter service is temporarily unavailable");
    }

    @Test
    void translatesCallNotPermittedToServiceUnavailable() {
        var openBreaker = CircuitBreaker.ofDefaults("fanpageAmenitiesClient");
        var notPermitted = CallNotPermittedException.createCallNotPermittedException(openBreaker);
        assertThatThrownBy(() -> factory.create(notPermitted).getPlacesByAmenities(List.of("wifi")))
                .isInstanceOf(ServiceUnavailableException.class)
                .hasMessage("Amenity filter service is temporarily unavailable");
    }
}
