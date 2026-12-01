package me.antir.abilityframework.data.combat;

import com.hypixel.hytale.server.core.meta.MetaKey;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import me.antir.abilityframework.systems.FoldDamageModifiersSystem;

/**
 * A mutable, order-independent accumulator that rides on a {@link Damage} event as metadata.
 *
 * <p>The problem this solves: many pipeline systems each want to nudge the damage amount, but if
 * each one calls {@code damage.setAmount(...)} directly, system <em>registration order</em> leaks
 * into the result (a {@code +10} before a {@code ×0.5} is not the same as after). Instead, every
 * mitigation/boost system only contributes into the buckets here, and a single
 * {@link FoldDamageModifiersSystem} collapses them deterministically right before the engine
 * applies the hit.
 *
 * <p>Registered as a non-persistent {@code MetaKey} on {@link Damage#META_REGISTRY}. The supplier
 * means {@code damage.getMetaObject(KEY)} lazily creates a fresh accumulator on first access, so
 * systems can read-modify-write without anyone having to {@code put} it first.
 */
public final class DamageModifiers
{
    /** Metadata key for the per-event accumulator. Lazily created on first {@code getMetaObject}. */
    public static final MetaKey<DamageModifiers> KEY = Damage.META_REGISTRY.registerMetaObject(d -> new DamageModifiers());

    /** Additive bucket, applied to the base before the multiplier. May be negative (flat reduction). */
    public float flatBonus = 0f;

    /** Multiplicative bucket. Each contributor multiplies in (e.g. {@code ×1.2}, {@code ×0.5}). */
    public float multiplier = 1f;

    /** Attacker-side armour penetration, written in phase 1 and consumed by target armour systems. */
    public float penetration = 0f;

    public DamageModifiers()
    {
    }

    public void addFlat(float amount)
    {
        this.flatBonus += amount;
    }

    public void multiply(float factor)
    {
        this.multiplier *= factor;
    }

    public void addPenetration(float amount)
    {
        this.penetration += amount;
    }

    /** Folds the buckets into a final, non-negative amount: {@code max(0, (base + flat) * mult)}. */
    public float apply(float base)
    {
        float result = (base + flatBonus) * multiplier;
        return Math.max(result, 0f);
    }

    /**
     * No-op touch that forces this class to load (and thus its {@link #KEY} to register) at a
     * controlled point during plugin setup, before any {@link Damage} event is built.
     */
    public static void init()
    {
    }
}
