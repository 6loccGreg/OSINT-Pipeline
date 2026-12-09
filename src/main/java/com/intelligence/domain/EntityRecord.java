package com.intelligence.domain;

import com.intelligence.domain.NormalizationTypes.EntityType;
import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

@Entity(name = "EntityRecord")
@Table(name = "entity")
public class EntityRecord {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private EntityType type;

    @Column(name = "canonical_name", nullable = false, columnDefinition = "text")
    private String canonicalName;

    @Column(columnDefinition = "text")
    private String description;

    @Column(name = "wikidata_qid")
    private String wikidataQid;

    @Column(name = "country_code", columnDefinition = "bpchar(2)")
    private String countryCode;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private String attributes = "{}";

    @Column(name = "merged_into_id")
    private Long mergedIntoId;

    @Column(name = "first_seen_at")
    private Instant firstSeenAt;

    @Column(name = "last_seen_at")
    private Instant lastSeenAt;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public Long getId() { return id; }
    public EntityType getType() { return type; }
    public void setType(EntityType type) { this.type = type; }
    public String getCanonicalName() { return canonicalName; }
    public void setCanonicalName(String canonicalName) { this.canonicalName = canonicalName; }
    public String getCountryCode() { return countryCode; }
    public void setCountryCode(String countryCode) { this.countryCode = countryCode; }
    public Long getMergedIntoId() { return mergedIntoId; }
}
