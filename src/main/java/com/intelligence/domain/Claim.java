package com.intelligence.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.Instant;

@Entity
@Table(name = "claim")
public class Claim {
    public enum Status {
        UNVERIFIED, CORROBORATED, CONTESTED, REFUTED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "canonical_text", nullable = false, columnDefinition = "text")
    private String canonicalText;

    @Column(name = "normalized_hash", nullable = false, unique = true, columnDefinition = "bpchar(64)")
    private String normalizedHash;

    @Column(name = "credibility_grade", nullable = false, columnDefinition = "bpchar(1)")
    private String credibilityGrade = "6";

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, columnDefinition = "text")
    private Status status = Status.UNVERIFIED;

    @Column(name = "first_seen_at", nullable = false)
    private Instant firstSeenAt = Instant.now();

    @Column(name = "last_seen_at", nullable = false)
    private Instant lastSeenAt = Instant.now();

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public Long getId() { return id; }
    public String getCanonicalText() { return canonicalText; }
    public void setCanonicalText(String canonicalText) { this.canonicalText = canonicalText; }
    public String getNormalizedHash() { return normalizedHash; }
    public void setNormalizedHash(String normalizedHash) { this.normalizedHash = normalizedHash; }
    public String getCredibilityGrade() { return credibilityGrade; }
    public void setCredibilityGrade(String credibilityGrade) { this.credibilityGrade = credibilityGrade; }
    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }
    public Instant getFirstSeenAt() { return firstSeenAt; }
    public void setFirstSeenAt(Instant firstSeenAt) { this.firstSeenAt = firstSeenAt; }
    public Instant getLastSeenAt() { return lastSeenAt; }
    public void setLastSeenAt(Instant lastSeenAt) { this.lastSeenAt = lastSeenAt; }
    public Instant getCreatedAt() { return createdAt; }
}
