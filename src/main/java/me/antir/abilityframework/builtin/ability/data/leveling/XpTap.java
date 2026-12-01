package me.antir.abilityframework.builtin.ability.data.leveling;

import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.components.ValueOverridesComponent;
import me.antir.abilityframework.builtin.ability.data.values.Value;

import javax.annotation.Nullable;

/**
 * One way an ability earns its own experience: a standing rule that fires even when none of the
 * ability's programs is running (the {@code GrantExperience} verb is the in-program counterpart).
 *
 * <ul>
 * <li>{@code "On"}: the {@link XpKinds} moment.</li>
 * <li>{@code "Amount"}: a {@link Value}, so it scales by level and carries the {@code Experience} tag,
 *     the kind name and the ability's tags for modifiers to match. Must resolve at
 *     {@code Stage.BUILD} or earlier: a tap has no cast.</li>
 * <li>{@code "PerHit"}: for a magnitude kind, grant flat per event instead of per unit.</li>
 * <li>{@code "By"}: {@code "This"} (only when this ability caused it) or {@code "Any"}.
 *     Non-attributable kinds are always Any.</li>
 * <li>{@code "To"}: the ability that receives the XP; empty for this one. Required on
 *     {@code LevelUp}. A recipient the entity does not know drops the grant.</li>
 * </ul>
 */
public final class XpTap
{
    public static final XpTap[] EMPTY_ARRAY = new XpTap[0];

    private final int kind;
    private final Value amount;
    private final boolean perHit;
    private final boolean anySource;
    private final String to;
    @Nullable
    private final AbilityKey target;

    public XpTap(int kind, Value amount, boolean perHit, boolean anySource, String to)
    {
        this.kind = kind;
        this.amount = amount;
        this.perHit = perHit;
        this.anySource = anySource;
        this.to = to != null ? to : "";
        this.target = this.to.isEmpty() ? null : AbilityKey.of(this.to);
    }

    public int kind() {
        return this.kind;
    }

    public boolean perHit() {
        return this.perHit;
    }

    public boolean anySource() {
        return this.anySource;
    }

    /** The recipient ability id, or {@code ""} for the one that earned it. */
    public String to() {
        return this.to;
    }

    /** {@link #to()} as a key, or null for the one that earned it. */
    @Nullable
    public AbilityKey target() {
        return this.target;
    }

    /**
     * What this tap is worth for one occurrence, at the row's current level.
     *
     * @param magnitude the kind's measure (damage, levels gained); 1 for a flat kind
     */
    public float resolve(int level, @Nullable ValueOverridesComponent overrides, long tick, int tps, float magnitude)
    {
        float value = this.amount.resolveBaked(level, overrides, tick, tps);
        if (value <= 0.0f) return 0.0f;
        if (this.perHit || !XpKinds.isScaled(this.kind)) return value;
        return magnitude <= 0.0f ? 0.0f : value * magnitude;
    }

    @Override
    public String toString()
    {
        return "XpTap{" + XpKinds.nameOf(this.kind) + (this.perHit ? " perHit" : "")
            + (this.anySource ? " any" : "") + (this.to.isEmpty() ? "" : " -> " + this.to) + "}";
    }
}
