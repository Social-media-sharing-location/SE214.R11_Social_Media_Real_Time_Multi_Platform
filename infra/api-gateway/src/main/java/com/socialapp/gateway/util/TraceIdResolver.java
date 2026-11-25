package com.socialapp.gateway.util;

import org.springframework.http.HttpHeaders;

import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Resolves trace identifiers without reflecting malformed or unbounded client values. */
public final class TraceIdResolver {
    private static final Pattern TRACEPARENT = Pattern.compile(
            "^00-([0-9a-fA-F]{32})-([0-9a-fA-F]{16})-[0-9a-fA-F]{2}$");
    private static final Pattern HEX_TRACE_ID = Pattern.compile("^(?:[0-9a-fA-F]{16}|[0-9a-fA-F]{32})$");
    private static final Pattern CUSTOM_TRACE_ID = Pattern.compile("^[A-Za-z0-9_-]{8,64}$");

    private TraceIdResolver() {}

    public static String resolve(String internalTraceId, HttpHeaders headers) {
        if (isSafe(internalTraceId)) return internalTraceId;

        String traceparent = headers.getFirst("traceparent");
        if (traceparent != null) {
            Matcher match = TRACEPARENT.matcher(traceparent);
            if (match.matches() && isHexTraceId(match.group(1)) && !allZero(match.group(2))) {
                return match.group(1);
            }
        }

        String b3 = headers.getFirst("X-B3-TraceId");
        if (isHexTraceId(b3)) return b3;

        String requestTraceId = headers.getFirst("X-Trace-Id");
        if (isSafe(requestTraceId)) return requestTraceId;

        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    public static boolean isSafe(String value) {
        if (value == null) return false;
        if (HEX_TRACE_ID.matcher(value).matches()) return !allZero(value);
        return CUSTOM_TRACE_ID.matcher(value).matches();
    }

    private static boolean isHexTraceId(String value) {
        return value != null && HEX_TRACE_ID.matcher(value).matches() && !allZero(value);
    }

    private static boolean allZero(String value) {
        return value.chars().allMatch(character -> character == '0');
    }
}
