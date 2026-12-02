package com.intelligence.repository;

import com.intelligence.domain.SignalMetricSnapshot;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SignalMetricSnapshotRepository extends JpaRepository<SignalMetricSnapshot, Long> {
}
