package com.intelligence.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

@Entity
@Table(name = "watchlist")
public class Watchlist {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, columnDefinition = "text")
    private String name;

    @Column(columnDefinition = "text")
    private String description;

    @Column(nullable = false)
    private Boolean active = true;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(nullable = false, columnDefinition = "text[]")
    private String[] keywords = new String[0];

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(nullable = false, columnDefinition = "text[]")
    private String[] categories = new String[0];

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "entity_ids", nullable = false, columnDefinition = "bigint[]")
    private Long[] entityIds = new Long[0];

    @Column(name = "min_threat_level")
    private Short minThreatLevel;

    @Column(name = "radius_km")
    private Double radiusKm;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public Long getId() { return id; }
    public String getName() { return name; }
    public String getDescription() { return description; }
    public Boolean getActive() { return active; }
    public String[] getKeywords() { return keywords; }
    public String[] getCategories() { return categories; }
    public Long[] getEntityIds() { return entityIds; }
    public Short getMinThreatLevel() { return minThreatLevel; }
    public Double getRadiusKm() { return radiusKm; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
