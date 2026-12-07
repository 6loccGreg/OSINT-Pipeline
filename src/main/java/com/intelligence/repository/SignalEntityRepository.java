package com.intelligence.repository;

import com.intelligence.domain.SignalEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface SignalEntityRepository extends JpaRepository<SignalEntity, Long> {
    @Query(value = """
            WITH RECURSIVE entity_chain(id) AS (
              SELECT id FROM entity WHERE id = :canonicalEntityId
              UNION
              SELECT e.id FROM entity e
              JOIN entity_chain chain ON e.merged_into_id = chain.id
            )
            SELECT se.*
            FROM signal_entity se
            JOIN entity_chain chain ON chain.id = se.entity_id
            ORDER BY se.id
            """, nativeQuery = true)
    List<SignalEntity> findByCanonicalEntityId(@Param("canonicalEntityId") Long canonicalEntityId);
}
