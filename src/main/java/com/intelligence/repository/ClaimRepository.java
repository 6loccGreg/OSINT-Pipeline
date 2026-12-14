package com.intelligence.repository;

import com.intelligence.domain.Claim;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ClaimRepository extends JpaRepository<Claim, Long> {
    Optional<Claim> findByNormalizedHash(String normalizedHash);
}
