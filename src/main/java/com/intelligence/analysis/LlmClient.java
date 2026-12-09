package com.intelligence.analysis;

import java.math.BigDecimal;

public interface LlmClient {
    String getModelName();
    String getModelVersion();
    ClientResponse analyze(String prompt) throws Exception;

    record ClientResponse(
            String rawOutput,
            Integer inputTokens,
            Integer outputTokens,
            BigDecimal costUsd,
            int latencyMs
    ) {}

    final class ClientException extends Exception {
        private final Integer inputTokens;
        private final Integer outputTokens;
        private final BigDecimal costUsd;
        private final Integer latencyMs;

        public ClientException(String message, Integer inputTokens, Integer outputTokens,
                               BigDecimal costUsd, Integer latencyMs) {
            super(message);
            this.inputTokens = inputTokens;
            this.outputTokens = outputTokens;
            this.costUsd = costUsd;
            this.latencyMs = latencyMs;
        }

        public ClientException(String message, Integer inputTokens, Integer outputTokens,
                               BigDecimal costUsd, Integer latencyMs, Throwable cause) {
            super(message, cause);
            this.inputTokens = inputTokens;
            this.outputTokens = outputTokens;
            this.costUsd = costUsd;
            this.latencyMs = latencyMs;
        }

        public Integer inputTokens() { return inputTokens; }
        public Integer outputTokens() { return outputTokens; }
        public BigDecimal costUsd() { return costUsd; }
        public Integer latencyMs() { return latencyMs; }
    }
}

