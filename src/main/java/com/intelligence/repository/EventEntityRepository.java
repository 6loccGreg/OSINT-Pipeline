package com.intelligence.repository;

import com.intelligence.domain.EventEntity;
import com.intelligence.domain.EventEntityKey;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface EventEntityRepository extends JpaRepository<EventEntity, EventEntityKey> {
    List<EventEntity> findByEventIdOrderByEntityIdAsc(Long eventId);
}
