package com.intelligence.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.Instant;

@Entity
@Table(name = "claim_evidence")
public class ClaimEvidence {
    public enum SourceStance {
        ASSERTS, REPORTS_OTHERS, DENIES, QUESTIONS
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "claim_id", nullable = false)
    private Long claimId;

    @Column(name = "signal_id", nullable = false)
    private Long signalId;

    @Column(name = "analysis_run_id", nullable = false)
    private Long analysisRunId;

    @Enumerated(EnumType.STRING)
    @Column(name = "source_stance", nullable = false, columnDefinition = "text")
    private SourceStance sourceStance;

    @Column(name = "attributed_to", columnDefinition = "text")
    private String attributedTo;

    @Column(name = "extracted_text", nullable = false, columnDefinition = "text")
    private String extractedText;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public Long getId() { return id; }
    public Long getClaimId() { return claimId; }
    public void setClaimId(Long claimId) { this.claimId = claimId; }
    public Long getSignalId() { return signalId; }
    public void setSignalId(Long signalId) { this.signalId = signalId; }
    public Long getAnalysisRunId() { return analysisRunId; }
    public void setAnalysisRunId(Long analysisRunId) { this.analysisRunId = analysisRunId; }
    public SourceStance getSourceStance() { return sourceStance; }
    public void setSourceStance(SourceStance sourceStance) { this.sourceStance = sourceStance; }
    public String getAttributedTo() { return attributedTo; }
    public void setAttributedTo(String attributedTo) { this.attributedTo = attributedTo; }
    public String getExtractedText() { return extractedText; }
    public void setExtractedText(String extractedText) { this.extractedText = extractedText; }
    public Instant getCreatedAt() { return createdAt; }
}
