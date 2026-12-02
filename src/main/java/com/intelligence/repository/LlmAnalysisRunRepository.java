package com.intelligence.repository;

import com.intelligence.domain.LlmAnalysisRun;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import java.util.List;
import java.util.Optional;

public interface LlmAnalysisRunRepository extends JpaRepository<LlmAnalysisRun, Long> {
    List<LlmAnalysisRun> findBySignalId(Long signalId);
    Optional<LlmAnalysisRun> findBySignalIdAndIsCurrentTrue(Long signalId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE LlmAnalysisRun r SET r.isCurrent = false WHERE r.signalId = :signalId AND r.isCurrent = true")
    void clearCurrentForSignal(Long signalId);

    long countBySignalIdAndStatusNot(Long signalId, String status);

    long countBySignalIdAndStatus(Long signalId, String status);
}
