package com.intelligence.repository;

import com.intelligence.domain.SignalLocation;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SignalLocationRepository extends JpaRepository<SignalLocation, Long> {
}
