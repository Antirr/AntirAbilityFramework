package me.antir.abilityframework.builtin.ability3.core.unlock;

import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

import javax.annotation.Nullable;

/**
 * One gate on whether an ability is UNLOCKED for an entity (slottable/usable) — a layer
 * orthogonal to the cast-time guard actions. Unlike a cast guard, this is evaluated OUTSIDE any in-flight cast (no
 * targets, RNG or charge), for an entity, against an ability that may not even be in the
 * book yet, so it has its own interface, registry ({@code AbilityRegistries.UNLOCK_REQUIREMENTS})
 * and lightweight {@link UnlockContext}. One-shot vs persistent is decided by which list a
 * requirement sits in on the asset ({@code Unlock.Require} vs {@code Unlock.Sustain}), not
 * by the requirement itself.
 */
public interface UnlockRequirement
{
    /** Shared "no gates" array — an ungated asset is the common case, so it need not allocate. */
    UnlockRequirement[] EMPTY = new UnlockRequirement[0];

    boolean isMet(UnlockContext ctx);

    /** Link pass (asset compile time): resolve names to interned indexes once. */
    default void link(LinkContext ctx) {}

    /**
     * One short player-facing phrase naming what this gate wants ("Speed 10", "Control rank 3"), or
     * null when the requirement has nothing readable to say.
     *
     * <p>Surfaces that list requirements — the skill tree's detail panel above all — used to guess
     * from the class name, which produced "Attribute" for every attribute gate no matter which one.
     * Null keeps that fallback available rather than forcing every type to invent wording.
     */
    @Nullable
    default String describe() {
        return null;
    }

    /**
     * Declares which ENTITY ATTRIBUTES this requirement reads, so a listener watching attribute
     * changes can skip re-evaluating things the change cannot possibly affect. Purely an
     * optimisation hint: it must never be narrower than the truth, but reporting too much only
     * costs wasted work.
     *
     * <p>The default is {@link AttributeDependencySink#unknown()} — a requirement that has not
     * declared itself is assumed to depend on everything, so adding a new requirement type can
     * never silently break a filter that relies on this.
     */
    default void collectAttributeDependencies(AttributeDependencySink sink) {
        sink.unknown();
    }

    /** Collector for {@link #collectAttributeDependencies}. */
    interface AttributeDependencySink
    {
        /** This requirement reads the attribute at {@code index}. */
        void attribute(int index);

        /** This requirement may depend on anything — disables filtering for the owner. */
        void unknown();

        /** This requirement reads no entity attributes at all. */
        default void none() {}
    }
}
