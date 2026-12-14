package com.intelligence.repository;

import com.intelligence.domain.Event;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface EventRepository extends JpaRepository<Event, Long> {
    List<Event> findByStatusOrderByIdAsc(Event.Status status);
}
