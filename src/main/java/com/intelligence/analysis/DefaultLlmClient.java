package com.intelligence.analysis;

import java.math.BigDecimal;
import org.springframework.stereotype.Component;

@Component
public class DefaultLlmClient implements LlmClient {
    @Override public String getModelName() { return "default-model"; }
    @Override public String getModelVersion() { return "v1"; }
    @Override public ClientResponse analyze(String prompt) {
        return new ClientResponse("{}", 0, 0, BigDecimal.ZERO, 0);
    }
}
