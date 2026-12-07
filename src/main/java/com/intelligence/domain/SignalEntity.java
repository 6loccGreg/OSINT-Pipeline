package com.intelligence.domain;

import com.intelligence.domain.NormalizationTypes.EntityRole;
import jakarta.persistence.*;

@Entity
@Table(name = "signal_entity")
public class SignalEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "signal_id", nullable = false)
    private Long signalId;

    @Column(name = "analysis_run_id", nullable = false)
    private Long analysisRunId;

    @Column(name = "entity_id", nullable = false)
    private Long entityId;

    @Column(name = "surface_form", nullable = false, columnDefinition = "text")
    private String surfaceForm;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, columnDefinition = "text")
    private EntityRole role;

    @Column(name = "sentiment_score")
    private Short sentimentScore;

    @Column(name = "resolution_confidence", nullable = false)
    private Short resolutionConfidence;

    @Column(name = "resolution_method", nullable = false, columnDefinition = "text")
    private String resolutionMethod;
}
