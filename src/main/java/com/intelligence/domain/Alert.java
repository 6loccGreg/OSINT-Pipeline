package com.intelligence.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

@Entity
@Table(name = "alert")
public class Alert {
    public enum Status {
        OPEN, ACKNOWLEDGED, DISMISSED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "watchlist_id", nullable = false)
    private Long watchlistId;

    @Column(name = "signal_id", nullable = false)
    private Long signalId;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "matched_rules", nullable = false, columnDefinition = "text[]")
    private String[] matchedRules = new String[0];

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, columnDefinition = "text")
    private Status status = Status.OPEN;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "acknowledged_at")
    private Instant acknowledgedAt;

    public Long getId() { return id; }
    public Long getWatchlistId() { return watchlistId; }
    public Long getSignalId() { return signalId; }
    public String[] getMatchedRules() { return matchedRules; }
    public Status getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getAcknowledgedAt() { return acknowledgedAt; }
}
