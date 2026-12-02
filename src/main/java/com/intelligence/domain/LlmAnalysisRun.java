package com.intelligence.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "llm_analysis_run")
public class LlmAnalysisRun {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "signal_id", nullable = false)
    private Long signalId;

    @Column(name = "prompt_template_id", nullable = false)
    private Long promptTemplateId;

    @Column(name = "prompt_hash", nullable = false, columnDefinition = "bpchar(64)")
    private String promptHash;

    @Column(nullable = false)
    private String model;

    @Column(name = "model_version")
    private String modelVersion;

    @Column(name = "schema_version", nullable = false)
    private String schemaVersion;

    @Column(nullable = false)
    private String status; // SUCCEEDED, FAILED, INVALID_OUTPUT

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private String output = "{}";

    @Column(columnDefinition = "text")
    private String error;

    @Column
    private String headline;

    @Column(columnDefinition = "text")
    private String summary;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(nullable = false, columnDefinition = "text[]")
    private String[] keywords = new String[0];

    @Column
    private String category;

    @Column(name = "urgency_score")
    private Short urgencyScore;

    @Column(name = "threat_level_score")
    private Short threatLevelScore;

    @Column(name = "confidence_score")
    private Short confidenceScore;

    @Column(name = "sentiment_score")
    private Short sentimentScore;

    @Column(name = "input_tokens")
    private Integer inputTokens;

    @Column(name = "output_tokens")
    private Integer outputTokens;

    @Column(name = "cost_usd", precision = 10, scale = 6)
    private BigDecimal costUsd;

    @Column(name = "latency_ms")
    private Integer latencyMs;

    @Column(name = "is_current", nullable = false)
    private Boolean isCurrent = false;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public Long getId() { return id; }
    public Long getSignalId() { return signalId; }
    public void setSignalId(Long signalId) { this.signalId = signalId; }
    public Long getPromptTemplateId() { return promptTemplateId; }
    public void setPromptTemplateId(Long promptTemplateId) { this.promptTemplateId = promptTemplateId; }
    public String getPromptHash() { return promptHash; }
    public void setPromptHash(String promptHash) { this.promptHash = promptHash; }
    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }
    public String getModelVersion() { return modelVersion; }
    public void setModelVersion(String modelVersion) { this.modelVersion = modelVersion; }
    public String getSchemaVersion() { return schemaVersion; }
    public void setSchemaVersion(String schemaVersion) { this.schemaVersion = schemaVersion; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getOutput() { return output; }
    public void setOutput(String output) { this.output = output; }
    public String getError() { return error; }
    public void setError(String error) { this.error = error; }
    public String getHeadline() { return headline; }
    public void setHeadline(String headline) { this.headline = headline; }
    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }
    public String[] getKeywords() { return keywords; }
    public void setKeywords(String[] keywords) { this.keywords = keywords; }
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }
    public Short getUrgencyScore() { return urgencyScore; }
    public void setUrgencyScore(Short urgencyScore) { this.urgencyScore = urgencyScore; }
    public Short getThreatLevelScore() { return threatLevelScore; }
    public void setThreatLevelScore(Short threatLevelScore) { this.threatLevelScore = threatLevelScore; }
    public Short getConfidenceScore() { return confidenceScore; }
    public void setConfidenceScore(Short confidenceScore) { this.confidenceScore = confidenceScore; }
    public Short getSentimentScore() { return sentimentScore; }
    public void setSentimentScore(Short sentimentScore) { this.sentimentScore = sentimentScore; }
    public Integer getInputTokens() { return inputTokens; }
    public void setInputTokens(Integer inputTokens) { this.inputTokens = inputTokens; }
    public Integer getOutputTokens() { return outputTokens; }
    public void setOutputTokens(Integer outputTokens) { this.outputTokens = outputTokens; }
    public BigDecimal getCostUsd() { return costUsd; }
    public void setCostUsd(BigDecimal costUsd) { this.costUsd = costUsd; }
    public Integer getLatencyMs() { return latencyMs; }
    public void setLatencyMs(Integer latencyMs) { this.latencyMs = latencyMs; }
    public Boolean getIsCurrent() { return isCurrent; }
    public void setIsCurrent(Boolean isCurrent) { this.isCurrent = isCurrent; }
    public Instant getCreatedAt() { return createdAt; }
}

