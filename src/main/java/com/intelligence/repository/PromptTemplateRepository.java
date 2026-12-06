package com.intelligence.repository;

import com.intelligence.domain.PromptTemplate;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface PromptTemplateRepository extends JpaRepository<PromptTemplate, Long> {
    Optional<PromptTemplate> findByNameAndVersion(String name, Integer version);
}
