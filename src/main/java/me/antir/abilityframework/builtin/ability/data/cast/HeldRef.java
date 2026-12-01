package me.antir.abilityframework.builtin.ability.data.cast;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nullable;

/**
 * One held entity, replaced when a new one is taken ("I have grabbed that orb"). Kept on the caster,
 * not the cast or construct, so a grab by one move survives to a throw by another.
 */
public final class HeldRef implements EntityRefs
{
    @Nullable
    private Ref<EntityStore> entity;

    /** Tick it was taken; tells an unborn ref from a dead one. */
    private long since;

    public HeldRef(@Nullable Ref<EntityStore> entity, long since)
    {
        this.entity = entity;
        this.since = since;
    }

    public void hold(@Nullable Ref<EntityStore> entity, long tick)
    {
        this.entity = entity;
        this.since = tick;
    }

    @Nullable
    @Override
    public Ref<EntityStore> first(long tick)
    {
        Ref<EntityStore> held = this.entity;
        if (held == null) return null;
        // Recorded this tick: possibly unborn, so isValid cannot judge it yet.
        if (held.isValid() || this.since >= tick) return held;

        this.entity = null;
        return null;
    }

    @Override
    public int count(long tick) {
        return first(tick) != null ? 1 : 0;
    }

    @Nullable
    @Override
    public Ref<EntityStore> oldest(long tick) {
        return first(tick);
    }

    @Override
    public boolean forget(@Nullable Ref<EntityStore> entity)
    {
        if (entity == null || this.entity != entity) return false;
        this.entity = null;
        return true;
    }

    @Override
    public boolean isEmpty() {
        return this.entity == null;
    }

    @Override
    public EntityRefs copy() {
        return new HeldRef(this.entity, this.since);
    }
}
