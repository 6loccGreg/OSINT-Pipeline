package com.intelligence.repository;

import com.intelligence.domain.EntityAlias;
import com.intelligence.domain.EntityAliasKey;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface EntityAliasRepository extends JpaRepository<EntityAlias, EntityAliasKey> {
    @Query(value = "SELECT * FROM entity_alias WHERE lower(alias) = lower(:alias)", nativeQuery = true)
    List<EntityAlias> findByLowerAlias(@Param("alias") String alias);
}
