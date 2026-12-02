package com.intelligence.domain;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "ingestion_run")
public class IngestionRun {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "source_channel_id", nullable = false, updatable = false)
    private Long sourceChannelId;

    @Column(name = "started_at", nullable = false, updatable = false, insertable = false)
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(nullable = false)
    private String status = "RUNNING";

    @Column(name = "first_message_id")
    private Long firstMessageId;

    @Column(name = "last_message_id")
    private Long lastMessageId;

    @Column(name = "messages_seen", nullable = false)
    private Integer messagesSeen = 0;

    @Column(name = "messages_inserted", nullable = false)
    private Integer messagesInserted = 0;

    @Column
    private String error;

    public Long getId() { return id; }
    public Long getSourceChannelId() { return sourceChannelId; }
    public void setSourceChannelId(Long sourceChannelId) { this.sourceChannelId = sourceChannelId; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getFinishedAt() { return finishedAt; }
    public void setFinishedAt(Instant finishedAt) { this.finishedAt = finishedAt; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Integer getMessagesSeen() { return messagesSeen; }
    public void setMessagesSeen(Integer messagesSeen) { this.messagesSeen = messagesSeen; }
    public Integer getMessagesInserted() { return messagesInserted; }
    public void setMessagesInserted(Integer messagesInserted) { this.messagesInserted = messagesInserted; }
    public String getError() { return error; }
    public void setError(String error) { this.error = error; }
}
