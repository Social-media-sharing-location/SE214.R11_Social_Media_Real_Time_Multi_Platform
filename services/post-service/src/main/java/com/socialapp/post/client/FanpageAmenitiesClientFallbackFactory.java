package com.socialapp.post.client;

import com.socialapp.common.exception.BadRequestException;
import com.socialapp.common.exception.ServiceUnavailableException;
import feign.FeignException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.openfeign.FallbackFactory;
import org.springframework.stereotype.Component;

import java.util.List;

@Slf4j
@Component
public class FanpageAmenitiesClientFallbackFactory implements FallbackFactory<FanpageAmenitiesClient> {

    @Override
    public FanpageAmenitiesClient create(Throwable cause) {
        return amenityIds -> {
            Throwable current = cause;
            for (int depth = 0; current != null && depth <= 5; depth++) {
                if (current instanceof BadRequestException badRequest) {
                    throw badRequest;
                }
                if (current instanceof FeignException.BadRequest) {
                    throw new BadRequestException("Unsupported amenity ID");
                }
                if (current.getCause() == current) {
                    break;
                }
                current = current.getCause();
            }
            log.warn("fanpage-service unavailable while filtering places by amenities {}: {}",
                    amenityIds, cause == null ? "unknown" : cause.getMessage());
            throw new ServiceUnavailableException("Amenity filter service is temporarily unavailable");
        };
    }
}
