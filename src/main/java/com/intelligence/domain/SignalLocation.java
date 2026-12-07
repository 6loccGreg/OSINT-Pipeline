package com.intelligence.domain;

import com.intelligence.domain.NormalizationTypes.GeolocationMethod;
import com.intelligence.domain.NormalizationTypes.LocationRole;
import com.intelligence.domain.NormalizationTypes.Precision;
import jakarta.persistence.*;

@Entity
@Table(name = "signal_location")
public class SignalLocation {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "signal_id", nullable = false)
    private Long signalId;

    @Column(name = "analysis_run_id", nullable = false)
    private Long analysisRunId;

    @Column(name = "place_id", nullable = false)
    private Long placeId;

    @Column(name = "surface_form", nullable = false, columnDefinition = "text")
    private String surfaceForm;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, columnDefinition = "text")
    private LocationRole role;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, columnDefinition = "text")
    private Precision precision;

    @Enumerated(EnumType.STRING)
    @Column(name = "geolocation_method", nullable = false, columnDefinition = "text")
    private GeolocationMethod geolocationMethod;

    @Column(nullable = false)
    private Short confidence;
}
