package com.intelligence.domain;

import com.intelligence.domain.NormalizationTypes.MentionKind;
import com.intelligence.domain.NormalizationTypes.MentionStatus;
import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

@Entity
@Table(name = "unresolved_mention")
public class UnresolvedMention {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "signal_id", nullable = false)
    private Long signalId;

    @Column(name = "analysis_run_id", nullable = false)
    private Long analysisRunId;

    @Enumerated(EnumType.STRING)
    @Column(name = "mention_kind", nullable = false, columnDefinition = "text")
    private MentionKind mentionKind;

    @Column(name = "surface_form", nullable = false, columnDefinition = "text")
    private String surfaceForm;

    @Column(columnDefinition = "text")
    private String role;

    @Column(name = "type_hint", columnDefinition = "text")
    private String typeHint;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private String candidates = "[]";

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, columnDefinition = "text")
    private MentionStatus status = MentionStatus.PENDING;

    @Column(name = "resolved_entity_id")
    private Long resolvedEntityId;

    @Column(name = "resolved_place_id")
    private Long resolvedPlaceId;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
}
