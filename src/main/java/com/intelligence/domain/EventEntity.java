package com.intelligence.domain;

import jakarta.persistence.*;

@Entity
@Table(name = "event_entity")
@IdClass(EventEntityKey.class)
public class EventEntity {
    @Id
    @Column(name = "event_id", nullable = false)
    private Long eventId;

    @Id
    @Column(name = "entity_id", nullable = false)
    private Long entityId;

    @Column(name = "mention_count", nullable = false)
    private Integer mentionCount;

    public Long getEventId() { return eventId; }
    public void setEventId(Long eventId) { this.eventId = eventId; }
    public Long getEntityId() { return entityId; }
    public void setEntityId(Long entityId) { this.entityId = entityId; }
    public Integer getMentionCount() { return mentionCount; }
    public void setMentionCount(Integer mentionCount) { this.mentionCount = mentionCount; }
}
