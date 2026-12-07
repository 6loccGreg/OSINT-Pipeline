package com.intelligence.repository;

import com.intelligence.domain.EntityRecord;
import com.intelligence.domain.NormalizationTypes.EntityType;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface EntityRepository extends JpaRepository<EntityRecord, Long> {
    Optional<EntityRecord> findByCanonicalNameAndTypeAndCountryCode(
            String canonicalName, EntityType type, String countryCode);
}
