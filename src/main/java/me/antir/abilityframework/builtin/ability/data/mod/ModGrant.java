package me.antir.abilityframework.builtin.ability.data.mod;

import me.antir.abilityframework.builtin.ability.api.AbilityApi;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.AbilityModsComponent;
import me.antir.abilityframework.builtin.ability.data.registry.ModRegistry;

import javax.annotation.Nullable;

/**
 * A builder that grants one mod to an entity, keyed by source.
 *
 * <pre>{@code
 * ModGrant.of("talent:Burning_Fists", "Burning_Fists").grant(access, ref, tick, tps);        // indefinite, not saved
 * ModGrant.of("Blessing", "Empowered_Strikes").seconds(30f).grant(access, ref, tick, tps);   // timed, saved
 * ModGrant.of("Rite", "Empowered_Strikes").stacks(3).grant(access, ref, tick, tps);
 * ModGrant.revoke(access, ref, "talent:Burning_Fists");
 * }</pre>
 *
 * <ul>
 * <li>The same source granting again replaces its row, so a source names the reason, not the
 *     occasion. Different sources' stacks add, capped by the mod's {@code Stacking.Max}.</li>
 * <li>Timed grants are saved (aged by time away); indefinite ones are not, since their granter must
 *     regrant them. {@link #persist(boolean)} overrides.</li>
 * </ul>
 */
public final class ModGrant
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    private final String source;
    private final String modId;

    private int stacks = 1;
    private float seconds;
    /** Null until overridden; see {@link #persists()}. */
    @Nullable
    private Boolean persist;

    private ModGrant(String source, String modId)
    {
        this.source = source;
        this.modId = modId;
    }

    /** @param modId the mod's asset id; an unloaded one is granted anyway and reaches nothing yet */
    public static ModGrant of(String source, String modId) {
        return new ModGrant(source, modId);
    }

    /** Stacks held by this source (default 1); clamped by the mod's ceiling, never refused. */
    public ModGrant stacks(int stacks)
    {
        this.stacks = stacks;
        return this;
    }

    /** Duration; zero means until revoked. */
    public ModGrant seconds(float seconds)
    {
        this.seconds = seconds;
        return this;
    }

    /** Overrides saving, e.g. an indefinite grant whose granter is itself persistent. */
    public ModGrant persist(boolean persist)
    {
        this.persist = persist;
        return this;
    }

    /** Whether this will be saved: by default, exactly when it has a duration. */
    public boolean persists() {
        return this.persist != null ? this.persist : this.seconds > 0.0f;
    }

    // ======================== GRANTING ========================
    /** Places it. False for an invalid entity or a missing source or mod id. */
    public boolean grant(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref, long tick, int tps)
    {
        if (ref == null || !ref.isValid()) return false;
        if (this.source == null || this.source.isEmpty() || this.modId == null || this.modId.isEmpty())
        {
            LOGGER.atWarning().log("ability mod grant needs both a source and a mod id; got '%s' -> '%s'",
                this.source, this.modId);
            return false;
        }

        AbilityModsComponent mods = access.getComponent(ref, AbilityModsComponent.getComponentType());
        if (mods == null) return false;

        mods.set(build(tick, tps));
        return true;
    }

    /** Builds the row without placing it. */
    public AbilityModsComponent.Row build(long tick, int tps)
    {
        long ticks = this.seconds > 0.0f ? Math.max(1L, (long) Math.ceil(this.seconds * Math.max(1, tps))) : 0L;
        long nowMs = System.currentTimeMillis();
        return AbilityModsComponent.row(this.source, this.modId, ModRegistry.IDS.intern(this.modId),
            Math.max(1, Math.min(this.stacks, ModStack.MAX_STACKS)),
            ticks > 0L ? tick + ticks : 0L,
            ticks > 0L ? nowMs + (long) (this.seconds * 1000.0f) : 0L,
            persists());
    }

    /** Lifts whatever a source granted; silent when it granted nothing. */
    public static boolean revoke(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref, String source) {
        return AbilityApi.revokeMods(access, ref, source);
    }
}
