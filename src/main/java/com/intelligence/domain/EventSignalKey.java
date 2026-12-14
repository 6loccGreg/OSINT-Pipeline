package com.intelligence.domain;

import java.io.Serializable;
import java.util.Objects;

public class EventSignalKey implements Serializable {
    private Long eventId;
    private Long signalId;

    public EventSignalKey() {
    }

    public EventSignalKey(Long eventId, Long signalId) {
        this.eventId = eventId;
        this.signalId = signalId;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof EventSignalKey that)) return false;
        return Objects.equals(eventId, that.eventId) && Objects.equals(signalId, that.signalId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(eventId, signalId);
    }
}
