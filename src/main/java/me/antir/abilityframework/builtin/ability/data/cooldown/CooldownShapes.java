package me.antir.abilityframework.builtin.ability.data.cooldown;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.AbilityCooldownsComponent;
import me.antir.abilityframework.builtin.ability.components.AbilityModsComponent;
import me.antir.abilityframework.builtin.ability.components.AbilityStorageComponent;
import me.antir.abilityframework.builtin.ability.components.ValueOverridesComponent;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityCast;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.LearnedAbility;
import me.antir.abilityframework.builtin.ability.data.actions.resource.CooldownCost;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.builtin.ability.data.mod.AbilityPrograms;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;

import javax.annotation.Nullable;

/**
 * What an entity's cooldown rows would be if armed right now: the {@code Cooldown} declaration
 * resolved against the caster as they are now. {@link #settle} writes it over live rows (a row
 * otherwise keeps the numbers from its last spend); {@link #declaredPool} answers for unspent pools.
 *
 * <p>Staleness is pulled lazily, at activation and readouts ({@link AbilityCooldownsComponent#takeShapes}):
 * <ul>
 * <li>A declaration that bakes (every number at {@code Stage.BUILD} or below) is re-read only when the
 *     overrides version, the mods version, or {@link #mark} (level changes) moves.</li>
 * <li>One that does not (a {@code Pool} reading {@code Grade}, a stat) is re-resolved every tick,
 *     only while the entity owns such a row.</li>
 * </ul>
 */
public final class CooldownShapes
{
    private CooldownShapes() {}

    // ======================== THE SEAM ========================
    /** Flags this entity's cooldown shapes as maybe moved, for writers the version stamps do not cover. */
    public static void mark(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref)
    {
        if (ref == null || !ref.isValid()) return;

        AbilityCooldownsComponent cooldowns = access.getComponent(ref, AbilityCooldownsComponent.getComponentType());
        if (cooldowns != null) cooldowns.markShapesDirty();
    }

    /**
     * Reshapes live rows if anything is due. Cheap when clean; call on every ask.
     *
     * @return how many rows were reshaped
     */
    public static int settle(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref,
                             long tick, int tps)
    {
        if (ref == null || !ref.isValid()) return 0;

        AbilityCooldownsComponent cooldowns = access.getComponent(ref, AbilityCooldownsComponent.getComponentType());
        // Before takeShapes: an entity with no rows must not consume the dirty flag.
        if (cooldowns == null || cooldowns.isEmpty()) return 0;

        AbilityModsComponent mods = access.getComponent(ref, AbilityModsComponent.getComponentType());
        ValueOverridesComponent overrides = access.getComponent(ref, ValueOverridesComponent.getComponentType());

        int due = cooldowns.takeShapes(mods != null ? mods.version : 0,
            overrides != null ? overrides.version : 0, tick);
        if (due == AbilityCooldownsComponent.SHAPES_NONE) return 0;

        return reshape(access, ref, cooldowns, overrides, tick, tps,
            due == AbilityCooldownsComponent.SHAPES_LIVE);
    }

    // ======================== RESHAPING ========================
    /**
     * Re-arms every existing row spelled {@code ability} or {@code ability/move} at the caster's
     * current numbers. Mints no rows and moves no running deadline.
     *
     * @param liveOnly skip rows whose declaration bakes (the per-tick poll). Only a full pass
     *                 updates the any-live census.
     */
    private static int reshape(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                               AbilityCooldownsComponent cooldowns, @Nullable ValueOverridesComponent overrides,
                               long tick, int tps, boolean liveOnly)
    {
        AbilityStorageComponent storage = access.getComponent(ref, AbilityStorageComponent.getComponentType());
        CooldownPool pool = cooldowns.pool();
        int reshaped = 0;
        boolean anyLive = false;

        for (int row = 0; row < pool.size(); row++)
        {
            int keyId = pool.keyAt(row);
            String key = CooldownKeys.name(keyId);
            String abilityId = abilityOf(key);
            if (abilityId == null) continue;

            // The caster's modded copy: mod-injected moves carry their own cooldowns.
            ProgramRegistry.Compiled compiled = AbilityPrograms.of(access, ref, abilityId, tick, tps);
            if (compiled == null) continue;

            Program program = key.length() == abilityId.length()
                ? compiled.execute()
                : compiled.move(compiled.indexOf(key.substring(abilityId.length() + 1)));

            CooldownCost cost = program != null ? program.cooldown(keyId) : null;
            if (cost == null) continue;

            anyLive |= cost.live();
            if (liveOnly && !cost.live()) continue;

            LearnedAbility learned = storage != null ? storage.getRow(abilityId) : null;
            AbilityContext ctx = probe(access, ref, program,
                learned != null ? learned.level() : LearnedAbility.DEFAULT_LEVEL, overrides, tick, tps);

            // Refresh first so arm compares against the charge count the clock has actually reached.
            pool.refresh(row, tick, tps);
            pool.arm(row,
                Math.max(1, Math.round(cost.pool().resolveNow(ctx, null))),
                cost.duration().resolveNow(ctx, null),
                cost.recover().resolveNow(ctx, null),
                cost.between().resolveNow(ctx, null),
                cost.gates(), tps);
            reshaped++;
        }

        // A live-only pass skipped baked rows, so its census would switch the poll off.
        if (!liveOnly) cooldowns.setAnyLiveShape(anyLive);
        return reshaped;
    }

    /**
     * The ability a row key names, or null. A {@code Group} spelled as an ability id shares that
     * ability's row, so reading it as that ability is intended.
     */
    @Nullable
    private static String abilityOf(@Nullable String key)
    {
        if (key == null || key.isEmpty() || key.charAt(0) == CooldownKeys.TAG_SIGIL) return null;

        int cut = key.indexOf('/');
        if (cut < 0) return ProgramRegistry.of(key) != null ? key : null;

        String abilityId = key.substring(0, cut);
        return cut > 0 && ProgramRegistry.of(abilityId) != null ? abilityId : null;
    }

    // ======================== READING A DECLARATION ========================
    /**
     * How many charges a program's {@code Cooldown} block declares for one row, or 0 when none: the
     * number the next spend would arm. Resolved through a probe context because {@code resolveBaked}
     * would drop live terms such as {@code Grade}.
     */
    public static int declaredPool(@Nullable Program program, int keyId,
                                   ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                   int level, @Nullable ValueOverridesComponent overrides, long tick, int tps)
    {
        CooldownCost cost = program != null ? program.cooldown(keyId) : null;
        if (cost == null) return 0;

        AbilityContext ctx = probe(access, ref, program, level, overrides, tick, tps);
        return Math.max(1, Math.round(cost.pool().resolveNow(ctx, null)));
    }

    /** A context belonging to no cast, carrying only the program (for its params) and the level. */
    private static AbilityContext probe(ComponentAccessor<EntityStore> access, Ref<EntityStore> ref,
                                        Program program, int level,
                                        @Nullable ValueOverridesComponent overrides, long tick, int tps)
    {
        AbilityCast cast = new AbilityCast();
        cast.program = program;
        cast.abilityId = program.abilityId();
        cast.level = Math.max(1, level);

        AbilityContext ctx = new AbilityContext(access, ref, cast, overrides, tick, tps);
        ctx.probing = true;
        return ctx;
    }
}
