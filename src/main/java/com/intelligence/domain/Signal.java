package com.intelligence.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.time.Instant;

@Entity
@Table(name = "signal")
public class Signal {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "source_channel_id", nullable = false, updatable = false)
    private Long sourceChannelId;

    @Column(name = "telegram_message_id", nullable = false, updatable = false)
    private Long telegramMessageId;

    @Column(name = "message_date", nullable = false, updatable = false)
    private Instant messageDate;

    @Column(name = "raw_text", nullable = false, updatable = false)
    private String rawText = "";

    @Column
    private String language;

    @Column(name = "content_hash", columnDefinition = "bpchar(64)", updatable = false)
    private String contentHash;

    @Column(name = "forwarded_from_channel_id", updatable = false)
    private Long forwardedFromChannelId;

    @Column(name = "forwarded_message_id", updatable = false)
    private Long forwardedMessageId;

    @Column(name = "reply_to_message_id", updatable = false)
    private Long replyToMessageId;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "urls", nullable = false, updatable = false)
    private String[] urls = new String[0];

    @Column(name = "has_media", nullable = false, updatable = false)
    private Boolean hasMedia = false;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "raw_payload", updatable = false)
    private String rawPayload;

    @Column(nullable = false)
    private String status = "NEW";

    @Column(name = "edited_at")
    private Instant editedAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    @Column(name = "created_at", nullable = false, updatable = false, insertable = false)
    private Instant createdAt;

    @Version
    @Column(nullable = false)
    private Long version = 0L;

    @Column(name = "current_run_id")
    private Long currentRunId;

    public Long getId() { return id; }
    public Long getSourceChannelId() { return sourceChannelId; }
    public void setSourceChannelId(Long sourceChannelId) { this.sourceChannelId = sourceChannelId; }
    public Long getTelegramMessageId() { return telegramMessageId; }
    public void setTelegramMessageId(Long telegramMessageId) { this.telegramMessageId = telegramMessageId; }
    public Instant getMessageDate() { return messageDate; }
    public void setMessageDate(Instant messageDate) { this.messageDate = messageDate; }
    public String getRawText() { return rawText; }
    public void setRawText(String rawText) { this.rawText = rawText; }
    public String getLanguage() { return language; }
    public void setLanguage(String language) { this.language = language; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Instant getDeletedAt() { return deletedAt; }
    public void setDeletedAt(Instant deletedAt) { this.deletedAt = deletedAt; }
    public Long getCurrentRunId() { return currentRunId; }
    public void setCurrentRunId(Long currentRunId) { this.currentRunId = currentRunId; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getEditedAt() { return editedAt; }
    public void setEditedAt(Instant editedAt) { this.editedAt = editedAt; }
}
