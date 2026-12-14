package com.intelligence.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.Instant;

@Entity
@Table(name = "signal_embedding")
@IdClass(SignalEmbeddingKey.class)
public class SignalEmbedding {
    @Id
    @Column(name = "signal_id", nullable = false)
    private Long signalId;

    @Id
    @Column(name = "model_name", nullable = false, columnDefinition = "text")
    private String modelName;

    @Column(nullable = false)
    private Integer dimensions;

    @Column(name = "content_hash", nullable = false, columnDefinition = "bpchar(64)")
    private String contentHash;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public Long getSignalId() { return signalId; }
    public String getModelName() { return modelName; }
    public Integer getDimensions() { return dimensions; }
    public String getContentHash() { return contentHash; }
    public Instant getCreatedAt() { return createdAt; }
}
