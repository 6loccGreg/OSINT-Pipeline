package com.intelligence.domain;

import com.intelligence.domain.NormalizationTypes.PlaceType;
import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.Instant;

@Entity
@Table(name = "place")
public class Place {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, columnDefinition = "text")
    private String name;

    @Column(name = "name_local", columnDefinition = "text")
    private String nameLocal;

    @Enumerated(EnumType.STRING)
    @Column(name = "place_type", nullable = false, columnDefinition = "text")
    private PlaceType placeType;

    @Column(name = "country_code", columnDefinition = "bpchar(2)")
    private String countryCode;

    @Column(name = "geonames_id")
    private Long geonamesId;

    @Column(name = "wikidata_qid")
    private String wikidataQid;

    @Column(name = "parent_place_id")
    private Long parentPlaceId;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public Long getId() { return id; }
    public String getName() { return name; }
    public String getNameLocal() { return nameLocal; }
    public PlaceType getPlaceType() { return placeType; }
    public String getCountryCode() { return countryCode; }
}
