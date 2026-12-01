package me.antir.abilityframework.builtin.ability3.component.construct;

import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.SummonTaming;

import java.util.UUID;

/**
 * What a {@link SummonInit} gets to work with at spawn time: the spawned NPC's {@code holder}
 * (pre-add — components can still be added), the live {@code store}, the {@code owner} (+ uuid)
 * and the spawning {@code abilityId}/{@code casterLevel}, plus the baseline {@link SummonTaming}
 * already on the holder for inits to author. Created by {@link SummonSpawner} inside the spawn's
 * preAddToWorld hook.
 */
public final class SummonContext
{
    public final Holder<EntityStore> holder;
    public final Store<EntityStore> store;
    public final Ref<EntityStore> owner;
    public final UUID ownerUuid;
    public final String abilityId;
    public final int casterLevel;
    public final SummonTaming taming;

    public SummonContext(Holder<EntityStore> holder, Store<EntityStore> store, Ref<EntityStore> owner,
                         UUID ownerUuid, String abilityId, int casterLevel, SummonTaming taming)
    {
        this.holder = holder;
        this.store = store;
        this.owner = owner;
        this.ownerUuid = ownerUuid;
        this.abilityId = abilityId;
        this.casterLevel = casterLevel;
        this.taming = taming;
    }
}
