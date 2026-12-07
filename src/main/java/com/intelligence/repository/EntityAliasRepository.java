package com.intelligence.repository;

import com.intelligence.domain.EntityAlias;
import com.intelligence.domain.EntityAliasKey;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EntityAliasRepository extends JpaRepository<EntityAlias, EntityAliasKey> {
}
