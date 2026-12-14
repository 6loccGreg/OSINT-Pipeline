package com.intelligence.repository;

import com.intelligence.domain.ClaimEvidence;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ClaimEvidenceRepository extends JpaRepository<ClaimEvidence, Long> {
    List<ClaimEvidence> findByClaimIdOrderByCreatedAtDesc(Long claimId);
}
