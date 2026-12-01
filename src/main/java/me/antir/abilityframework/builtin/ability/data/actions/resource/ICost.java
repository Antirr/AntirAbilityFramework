package me.antir.abilityframework.builtin.ability.data.actions.resource;

import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.cooldown.CooldownKeys;

import java.util.function.IntConsumer;

/**
 * One entry of a {@code Resources} block. Split into {@link #check} and {@link #pay} so a block is
 * all-or-nothing (every check before any pay) and a probe is just the check half.
 */
public interface ICost
{
    ICost[] EMPTY_ARRAY = new ICost[0];

    /**
     * Tag on every cost amount, beside the resource name, so {@code All: ["Cost"]} reaches every price
     * and {@code ["Cost", "CursedEnergy"]} one resource's. Cooldowns carry {@link #TAG_COOLDOWN}
     * instead.
     */
    String TAG_COST = "Cost";

    String TAG_COOLDOWN = "Cooldown";

    /** Must have no side effects: probes call it. */
    boolean check(AbilityContext ctx);

    /** Only called after every cost in the same block passed {@link #check}. */
    void pay(AbilityContext ctx);

    /**
     * True when settled at the end of the cast rather than where authored (a cooldown; see
     * {@link CooldownCost}). Lets the gesture diagnostic tell a wasted up-front cost from an unpaid one.
     */
    default boolean paysAtEnd() {
        return false;
    }

    /** What a refusal names, e.g. "Cursed Energy". Diagnostic only. */
    String describe();

    /** Cast-scoped data key slots this cost needs, as {@code IAction.declare}. */
    default void declare(IntConsumer out) {}

    /**
     * The current amount after live modifiers (the same value check and pay use), so a HUD can price
     * an ability from {@code Program.requirements}. Zero for non-quantities like cooldowns.
     */
    default float amount(AbilityContext ctx) {
        return 0.0f;
    }

    /** The resource spelling (matching the value's tag), or empty. */
    default String resource() {
        return "";
    }

    /**
     * The cooldown row this requirement reads, or {@code CooldownKeys.UNKNOWN}. Lets a readout ask a
     * move's own requirements instead of guessing a key (see {@code CooldownView#ofMove}).
     */
    default int cooldownKey() {
        return CooldownKeys.UNKNOWN;
    }
}
