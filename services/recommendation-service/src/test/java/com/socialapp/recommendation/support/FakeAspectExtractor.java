package com.socialapp.recommendation.support;

import com.socialapp.recommendation.ai.AspectExtractor;
import com.socialapp.recommendation.ai.AttributeOption;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Test double for {@link AspectExtractor} (the only fake of the AI strategy, kept under src/test on purpose).
 * Replies are scripted per review text; every call and its inputs are recorded.
 */
public class FakeAspectExtractor implements AspectExtractor {

    public static final String EMPTY_REPLY = "{\"aspects\":[]}";

    private final Map<String, String> repliesByContent = new java.util.concurrent.ConcurrentHashMap<>();
    private final List<String> receivedContents = Collections.synchronizedList(new ArrayList<>());
    private volatile boolean configured = true;
    private volatile long delayMillis;

    public void script(String reviewContent, String rawJsonReply) {
        repliesByContent.put(reviewContent, rawJsonReply);
    }

    /** Simulates a slow model so that concurrent requests really overlap. */
    public void setDelayMillis(long delayMillis) {
        this.delayMillis = delayMillis;
    }

    public void setConfigured(boolean configured) {
        this.configured = configured;
    }

    public List<String> receivedContents() {
        return receivedContents;
    }

    public int calls() {
        return receivedContents.size();
    }

    public void reset() {
        repliesByContent.clear();
        receivedContents.clear();
        configured = true;
        delayMillis = 0;
    }

    @Override
    public boolean isConfigured() {
        return configured;
    }

    @Override
    public String provider() {
        return "fake";
    }

    @Override
    public String model() {
        return "fake-model";
    }

    @Override
    public String extract(String reviewContent, List<AttributeOption> categoryAttributes) {
        receivedContents.add(reviewContent);
        if (delayMillis > 0) {
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        return repliesByContent.getOrDefault(reviewContent, EMPTY_REPLY);
    }
}
