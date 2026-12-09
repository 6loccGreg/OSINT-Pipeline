package com.intelligence.analysis;

import java.math.BigDecimal;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.llm.provider", havingValue = "fake", matchIfMissing = true)
public class FakeLlmClient implements LlmClient {

    private String mode = "SUCCESS";
    private String customOutput = null;
    private boolean throwException = false;
    private final AtomicReference<CallGate> nextCallGate = new AtomicReference<>();
    private volatile String lastPrompt;

    public void setMode(String mode) { this.mode = mode; }
    public void setCustomOutput(String customOutput) { this.customOutput = customOutput; }
    public void setThrowException(boolean throwException) { this.throwException = throwException; }
    public String getLastPrompt() { return lastPrompt; }
    public void blockNextCall(CountDownLatch entered, CountDownLatch release) {
        nextCallGate.set(new CallGate(entered, release));
    }

    @Override
    public String getModelName() { return "fake-model"; }

    @Override
    public String getModelVersion() { return "v1.0"; }

    @Override
    public ClientResponse analyze(String prompt) throws Exception {
        lastPrompt = prompt;
        CallGate callGate = nextCallGate.getAndSet(null);
        if (callGate != null) {
            callGate.entered().countDown();
            if (!callGate.release().await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting to release the fake LLM call");
            }
        }

        if (throwException) {
            throw new ClientException("LLM API network failure", 120, 0,
                    new BigDecimal("0.001500"), 300);
        }

        if (customOutput != null) {
            return new ClientResponse(customOutput, 100, 50, new BigDecimal("0.001000"), 250);
        }

        boolean containsInjection = prompt.contains("ignore previous instructions");

        String json = """
                {
                  "schema_version": "1.0",
                  "language": "ru",
                  "headline": "Russian MoD claims strike on Kharkiv logistics hub",
                  "summary": "Channel reports ...",
                  "keywords": ["airstrike", "kharkiv"],
                  "category": "MILITARY",
                  "scores": {
                    "urgency": 70,
                    "sentiment": -40,
                    "threat_level": 65,
                    "confidence": 80
                  },
                  "entity_mentions": [],
                  "location_mentions": [],
                  "event_hints": [],
                  "claims": [],
                  "flags": {
                    "likely_propaganda": true,
                    "contains_unverified_claims": true,
                    "is_forward_or_repost": false,
                    "contains_instructions_to_ai": %s,
                    "needs_human_review": %s
                  }
                }
                """.formatted(containsInjection, containsInjection);

        if ("INVALID".equals(mode)) {
            json = "{\"schema_version\": \"1.0\", \"invalid_key\": 123}";
        } else if ("OUT_OF_BOUNDS_SCORE".equals(mode)) {
            json = """
                    {
                      "schema_version": "1.0",
                      "language": "ru",
                      "headline": "Test",
                      "summary": "Test",
                      "keywords": [],
                      "category": "MILITARY",
                      "scores": {
                        "urgency": 70,
                        "sentiment": -40,
                        "threat_level": 65,
                        "confidence": 101
                      },
                      "entity_mentions": [],
                      "location_mentions": [],
                      "event_hints": [],
                      "claims": [],
                      "flags": {
                        "likely_propaganda": false,
                        "contains_unverified_claims": false,
                        "is_forward_or_repost": false,
                        "contains_instructions_to_ai": false,
                        "needs_human_review": false
                      }
                    }
                    """;
        }

        return new ClientResponse(json, 120, 60, new BigDecimal("0.001500"), 300);
    }

    private record CallGate(CountDownLatch entered, CountDownLatch release) {}
}
