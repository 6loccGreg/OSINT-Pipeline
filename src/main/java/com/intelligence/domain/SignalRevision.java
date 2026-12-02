package com.intelligence.domain;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "signal_revision")
public class SignalRevision {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "signal_id", nullable = false)
    private Long signalId;

    @Column(name = "revision_no", nullable = false)
    private Integer revisionNo;

    @Column(name = "raw_text", nullable = false)
    private String rawText;

    @Column(name = "edit_date")
    private Instant editDate;

    @Column(name = "observed_at", nullable = false)
    private Instant observedAt = Instant.now();

    public Long getId() { return id; }
    public Long getSignalId() { return signalId; }
    public void setSignalId(Long signalId) { this.signalId = signalId; }
    public Integer getRevisionNo() { return revisionNo; }
    public void setRevisionNo(Integer revisionNo) { this.revisionNo = revisionNo; }
    public String getRawText() { return rawText; }
    public void setRawText(String rawText) { this.rawText = rawText; }
    public Instant getEditDate() { return editDate; }
    public void setEditDate(Instant editDate) { this.editDate = editDate; }
}
