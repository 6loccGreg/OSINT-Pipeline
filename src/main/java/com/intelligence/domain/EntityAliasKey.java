package com.intelligence.domain;

import java.io.Serializable;
import java.util.Objects;

public class EntityAliasKey implements Serializable {
    private Long entityId;
    private String alias;

    public EntityAliasKey() {}

    public EntityAliasKey(Long entityId, String alias) {
        this.entityId = entityId;
        this.alias = alias;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof EntityAliasKey that)) return false;
        return Objects.equals(entityId, that.entityId) && Objects.equals(alias, that.alias);
    }

    @Override
    public int hashCode() {
        return Objects.hash(entityId, alias);
    }
}
