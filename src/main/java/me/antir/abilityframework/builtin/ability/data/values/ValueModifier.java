package me.antir.abilityframework.builtin.ability.data.values;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.ValueOverridesComponent;
import me.antir.abilityframework.components.PendingAttach;

import javax.annotation.Nullable;

/**
 * Builder for one value modifier granted to an entity (by a vow, debuff, attribute or command), in
 * authoring spellings; it compiles the matcher and row once.
 *
 * <pre>
 * ValueModifier.from("attribute:CursedEnergyEfficiency")
 *     .all(ICost.TAG_COST, "CursedEnergy").mult(0.8f).reduceOnly()
 *     .grant(access, ref, tick, tps);
 * ValueModifier.from("Vow:AllOrNothing").match("#Blade_Shrine/Cast/Damage").mult(2f)
 *     .grant(access, ref, tick, tps);
 * </pre>
 *
 * <p>{@link #reduceOnly()} clamps at grant (mult to at most 1, add to at most 0) rather than being
 * re-tested per read, so the product still commutes.
 */
public final class ValueModifier
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    private static final String[] NO_TAGS = new String[0];
    private static final String ANY_FIELD = "#*";

    private final String source;

    private String path = ANY_FIELD;
    private String[] all = NO_TAGS;
    private String[] any = NO_TAGS;

    private float add;
    private float mul = 1.0f;
    private float seconds;
    private boolean reduceOnly;
    /** Null means the duration-derived default ({@link #persists()}). */
    @Nullable
    private Boolean persist;

    private ValueModifier(String source) {
        this.source = source;
    }

    /**
     * {@code source} is the key that replaces and revokes; granting it twice replaces, so name the
     * reason, not the occasion.
     */
    public static ValueModifier from(String source) {
        return new ValueModifier(source);
    }

    /** {@code #Damage}, {@code #Fire_Ball/Cast/Damage}, {@code #*}. */
    public ValueModifier match(@Nullable String path)
    {
        this.path = path == null || path.isEmpty() ? ANY_FIELD : path;
        return this;
    }

    public ValueModifier all(String... tags)
    {
        this.all = tags != null ? tags : NO_TAGS;
        return this;
    }

    public ValueModifier any(String... tags)
    {
        this.any = tags != null ? tags : NO_TAGS;
        return this;
    }

    /** Added to a matching number before any multiplier applies. */
    public ValueModifier add(float amount)
    {
        this.add = amount;
        return this;
    }

    /** Several multipliers on one number compound. */
    public ValueModifier mult(float factor)
    {
        this.mul = factor;
        return this;
    }

    /** Zero or omitted means until revoked. */
    public ValueModifier seconds(float seconds)
    {
        this.seconds = seconds;
        return this;
    }

    public ValueModifier reduceOnly()
    {
        this.reduceOnly = true;
        return this;
    }

    /** Use {@code true} for an indefinite modifier whose granter is itself persistent. */
    public ValueModifier persist(boolean persist)
    {
        this.persist = persist;
        return this;
    }

    /**
     * By default saved exactly when it has a duration: a timed one ends on its own, while an
     * indefinite one's granter may not survive the reload to lift it (derived rows get regranted).
     */
    public boolean persists() {
        return this.persist != null ? this.persist : this.seconds > 0.0f;
    }

    // ======================== GRANTING ========================
    /** Compiles and places it. False (logged) when the matcher would not compile. */
    public boolean grant(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref, long tick, int tps)
    {
        if (ref == null || !ref.isValid() || this.source == null || this.source.isEmpty()) return false;

        ValueOverridesComponent.Row row = build(tick, tps);
        if (row == null) return false;

        ValueOverridesComponent overrides = PendingAttach.attach(access, ref,
            ValueOverridesComponent.getComponentType(), ValueOverridesComponent::new, tick);
        if (overrides == null) return false;

        overrides.set(row);
        return true;
    }

    /** Builds the row without placing it. */
    @Nullable
    public ValueOverridesComponent.Row build(long tick, int tps)
    {
        float appliedAdd = this.reduceOnly ? Math.min(0.0f, this.add) : this.add;
        float appliedMul = this.reduceOnly ? Math.min(1.0f, this.mul) : this.mul;

        ProgramLink link = new ProgramLink("modifier '" + this.source + "'");
        FieldMatcher matcher = FieldMatcher.compile(this.path, this.all, this.any, link);
        if (matcher == null)
        {
            LOGGER.atWarning().log("modifier '%s' was not granted: %s", this.source, link.firstError());
            return null;
        }

        long ticks = this.seconds > 0.0f ? Math.max(1L, (long) Math.ceil(this.seconds * Math.max(1, tps))) : 0L;
        long nowMs = System.currentTimeMillis();
        return ValueOverridesComponent.row(this.source, matcher, this.path, this.all, this.any,
            appliedAdd, appliedMul,
            ticks > 0L ? tick + ticks : 0L,
            ticks > 0L ? nowMs + (long) (this.seconds * 1000.0f) : 0L,
            persists());
    }
}
