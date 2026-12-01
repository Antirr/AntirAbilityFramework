package me.antir.abilityframework.builtin.ability.data.mod;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.components.AbilityModsComponent;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.builtin.ability.data.registry.ModRegistry;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;

import javax.annotation.Nullable;

/**
 * The compiled ability as one entity has it, with its mods applied: the seam every per-entity read
 * goes through. Callers with an entity in hand must ask here, never {@link ProgramRegistry#of}
 * (the file's version), or readouts and casts disagree.
 */
public final class AbilityPrograms
{
    private AbilityPrograms() {}

    // ======================== RESOLVING ========================
    /**
     * The ability as this entity has it, or null when nothing compiled under that id.
     *
     * @param tick for expiring timed grants
     * @param tps  only used to rebuild a restored deadline
     */
    @Nullable
    public static ProgramRegistry.Compiled of(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                              @Nullable String abilityId, long tick, int tps)
    {
        return of(access, ref, ProgramRegistry.of(abilityId), tick, tps);
    }

    @Nullable
    public static ProgramRegistry.Compiled of(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                              @Nullable AbilityKey key, long tick, int tps)
    {
        return of(access, ref, ProgramRegistry.of(key), tick, tps);
    }

    /** As above for a caller that already resolved the base. */
    @Nullable
    public static ProgramRegistry.Compiled of(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                              @Nullable ProgramRegistry.Compiled base, long tick, int tps)
    {
        if (base == null) return null;
        if (ModRegistry.isEmpty() || !ModRegistry.anyReaches(base.abilityIndex())) return base;

        AbilityModsComponent mods = ref != null && ref.isValid()
            ? access.getComponent(ref, AbilityModsComponent.getComponentType()) : null;
        return mods != null ? mods.resolve(base, tick, tps) : base;
    }

    /** For a caller with no clock: the entity's own world supplies it. Reads still use {@code access}. */
    @Nullable
    public static ProgramRegistry.Compiled of(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                              @Nullable AbilityKey key)
    {
        ProgramRegistry.Compiled base = ProgramRegistry.of(key);
        if (base == null || ref == null || !ref.isValid()) return base;
        return of(access, ref.getStore(), ref, base);
    }

    /** For a caller with no clock: the entity's own world supplies it. Reads still use {@code access}. */
    @Nullable
    public static ProgramRegistry.Compiled of(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                                              @Nullable String abilityId)
    {
        ProgramRegistry.Compiled base = ProgramRegistry.of(abilityId);
        if (base == null || ref == null || !ref.isValid()) return base;
        return of(access, ref.getStore(), ref, base);
    }

    /**
     * The store supplies only the clock; reads go through {@code access} (a {@code CommandBuffer} sees
     * same-tick grants the store cannot).
     */
    @Nullable
    public static ProgramRegistry.Compiled of(ComponentAccessor<EntityStore> access, @Nullable Store<EntityStore> store,
                                              @Nullable Ref<EntityStore> ref, @Nullable String abilityId) {
        return of(access, store, ref, ProgramRegistry.of(abilityId));
    }

    @Nullable
    public static ProgramRegistry.Compiled of(ComponentAccessor<EntityStore> access, @Nullable Store<EntityStore> store,
                                              @Nullable Ref<EntityStore> ref, @Nullable AbilityKey key) {
        return of(access, store, ref, ProgramRegistry.of(key));
    }

    /** As above for a caller that already resolved the base. */
    @Nullable
    public static ProgramRegistry.Compiled of(ComponentAccessor<EntityStore> access, @Nullable Store<EntityStore> store,
                                              @Nullable Ref<EntityStore> ref, @Nullable ProgramRegistry.Compiled base)
    {
        if (base == null || store == null) return base;
        return of(access, ref, base,
            store.getExternalData().getWorld().getTick(), store.getExternalData().getWorld().getTps());
    }

    /**
     * One move of an entity's ability, resolved through its variant. Base move indices are stable in
     * a variant (the merge keeps existing key positions; mod moves append).
     */
    @Nullable
    public static Program move(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                               @Nullable AbilityKey key, int moveIndex, long tick, int tps)
    {
        ProgramRegistry.Compiled compiled = of(access, ref, key, tick, tps);
        return compiled != null ? compiled.move(moveIndex) : null;
    }

    @Nullable
    public static Program move(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                               @Nullable String abilityId, int moveIndex, long tick, int tps)
    {
        ProgramRegistry.Compiled compiled = of(access, ref, abilityId, tick, tps);
        return compiled != null ? compiled.move(moveIndex) : null;
    }
}
