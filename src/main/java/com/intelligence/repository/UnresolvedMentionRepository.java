package com.intelligence.repository;

import com.intelligence.domain.UnresolvedMention;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UnresolvedMentionRepository extends JpaRepository<UnresolvedMention, Long> {
}
