package com.intelligence.domain;

import java.io.Serializable;
import java.util.Objects;

public class EventEntityKey implements Serializable {
    private Long eventId;
    private Long entityId;

    public EventEntityKey() {
    }

    public EventEntityKey(Long eventId, Long entityId) {
        this.eventId = eventId;
        this.entityId = entityId;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof EventEntityKey that)) return false;
        return Objects.equals(eventId, that.eventId) && Objects.equals(entityId, that.entityId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(eventId, entityId);
    }
}
