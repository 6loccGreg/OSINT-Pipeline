package com.intelligence.domain;

import java.io.Serializable;
import java.util.Objects;

public class SignalEmbeddingKey implements Serializable {
    private Long signalId;
    private String modelName;

    public SignalEmbeddingKey() {
    }

    public SignalEmbeddingKey(Long signalId, String modelName) {
        this.signalId = signalId;
        this.modelName = modelName;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof SignalEmbeddingKey that)) return false;
        return Objects.equals(signalId, that.signalId) && Objects.equals(modelName, that.modelName);
    }

    @Override
    public int hashCode() {
        return Objects.hash(signalId, modelName);
    }
}
