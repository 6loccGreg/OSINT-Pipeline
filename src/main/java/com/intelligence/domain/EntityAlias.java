package com.intelligence.domain;

import jakarta.persistence.*;

@Entity
@Table(name = "entity_alias")
@IdClass(EntityAliasKey.class)
public class EntityAlias {
    @Id
    @Column(name = "entity_id", nullable = false)
    private Long entityId;

    @Id
    @Column(nullable = false, columnDefinition = "text")
    private String alias;

    @Column(columnDefinition = "text")
    private String language;

    public Long getEntityId() { return entityId; }
    public String getAlias() { return alias; }
    public String getLanguage() { return language; }
}
