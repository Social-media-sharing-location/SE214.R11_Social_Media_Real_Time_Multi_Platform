package com.socialapp.recommendation.ai;

/**
 * An AI call failed or answered with something unusable. Messages must never contain review text or keys (NFR-06).
 */
public class AiProviderException extends RuntimeException {
    public AiProviderException(String message) {
        super(message);
    }

    public AiProviderException(String message, Throwable cause) {
        super(message, cause);
    }
}
