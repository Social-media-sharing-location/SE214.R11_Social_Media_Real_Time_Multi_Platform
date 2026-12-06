package com.socialapp.recommendation.ai;

import org.springframework.web.client.RestClientException;

import java.util.function.Supplier;

/** Failure translation shared by the vendor adapters. */
final class AiHttp {

    private AiHttp() {
    }

    /** Runs a vendor call; any transport/HTTP failure becomes an {@link AiProviderException} without the payload. */
    static <T> T call(String vendor, Supplier<T> request) {
        try {
            return request.get();
        } catch (RestClientException failure) {
            throw new AiProviderException(vendor + " request failed: " + failure.getClass().getSimpleName(), failure);
        }
    }
}
