package com.socialapp.fanpage.controller;

import com.socialapp.fanpage.exception.FanpageProfileException;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice(assignableTypes = {
        FanpagePlaceProfileController.class,
        AmenityController.class,
        FanpageController.class
})
@Order(-1)
public class FanpageProfileExceptionHandler {

    @ExceptionHandler(FanpageProfileException.class)
    public ResponseEntity<Map<String, Object>> handle(FanpageProfileException ex) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", false);
        body.put("message", ex.getMessage());
        body.put("code", ex.getCode());
        if (ex.getDetails() != null && !ex.getDetails().isEmpty()) {
            body.put("details", ex.getDetails());
        }
        body.put("timestamp", Instant.now().toString());
        return ResponseEntity.status(ex.getStatus()).body(body);
    }
}
