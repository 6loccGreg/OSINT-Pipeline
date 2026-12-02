package com.intelligence.domain;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "source_channel")
public class SourceChannel {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "telegram_channel_id", nullable = false, unique = true)
    private Long telegramChannelId;

    @Column
    private String username;

    @Column
    private String title;

    @Column
    private String language;

    @Column(name = "country_code", columnDefinition = "bpchar(2)")
    private String countryCode;

    @Column(nullable = false)
    private String affiliation = "UNKNOWN";

    @Column(name = "reliability_grade", nullable = false, columnDefinition = "bpchar(1)")
    private String reliabilityGrade = "F";

    @Column(nullable = false)
    private Boolean active = true;

    @Column(name = "last_scraped_message_id")
    private Long lastScrapedMessageId;

    @Column
    private String notes;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public Long getId() { return id; }
    public Long getTelegramChannelId() { return telegramChannelId; }
    public void setTelegramChannelId(Long telegramChannelId) { this.telegramChannelId = telegramChannelId; }
    public String getReliabilityGrade() { return reliabilityGrade; }
    public void setReliabilityGrade(String reliabilityGrade) { this.reliabilityGrade = reliabilityGrade; }
}
