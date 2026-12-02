package com.intelligence.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.time.Instant;
import java.util.Map;

@Entity
@Table(name = "signal_metric_snapshot")
public class SignalMetricSnapshot {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "signal_id", nullable = false, updatable = false)
    private Long signalId;

    @Column(name = "captured_at", nullable = false, updatable = false, insertable = false)
    private Instant capturedAt;

    @Column(name = "views")
    private Long views;

    @Column(name = "forwards")
    private Long forwards;

    @Column(name = "replies")
    private Long replies;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "reactions", nullable = false)
    private Map<String, Object> reactions;

    public Long getId() { return id; }
    public Long getSignalId() { return signalId; }
    public void setSignalId(Long signalId) { this.signalId = signalId; }
    public Instant getCapturedAt() { return capturedAt; }
    public Long getViews() { return views; }
    public void setViews(Long views) { this.views = views; }
    public Long getForwards() { return forwards; }
    public void setForwards(Long forwards) { this.forwards = forwards; }
    public Long getReplies() { return replies; }
    public void setReplies(Long replies) { this.replies = replies; }
    public Map<String, Object> getReactions() { return reactions; }
    public void setReactions(Map<String, Object> reactions) { this.reactions = reactions; }
}
