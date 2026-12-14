package com.intelligence.repository;

import com.intelligence.domain.EventSignal;
import com.intelligence.domain.EventSignalKey;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface EventSignalRepository extends JpaRepository<EventSignal, EventSignalKey> {
    List<EventSignal> findByEventIdOrderBySignalIdAsc(Long eventId);
    Optional<EventSignal> findFirstBySignalIdOrderByEventIdAsc(Long signalId);
}
