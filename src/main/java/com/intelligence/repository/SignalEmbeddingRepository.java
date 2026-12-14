package com.intelligence.repository;

import com.intelligence.domain.SignalEmbedding;
import com.intelligence.domain.SignalEmbeddingKey;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface SignalEmbeddingRepository extends JpaRepository<SignalEmbedding, SignalEmbeddingKey> {
    Optional<SignalEmbedding> findBySignalIdAndModelName(Long signalId, String modelName);
}
