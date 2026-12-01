package me.antir.abilityframework.builtin.ability.data.cast;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;

import javax.annotation.Nullable;

/**
 * One unresolved input press. The inert, queueable form of a {@code CastRequest} (which holds a live
 * store and buffer and must not outlive its dispatch); {@code InputSource} converts it.
 *
 * @param ability   fixed ability bypassing the loadout (ability-bound item), or {@link AbilityKey#NONE} to
 *                  let the slot decide
 * @param bar       bar to read the slot from, or null for the focused bar
 * @param input     button interned through {@link Inputs}; selects among the ability's moves
 * @param state     stance to arm on {@code ability} first, or null (see {@link #ofState})
 * @param casts     false only for a stance pick that is the whole action
 * @param move      move to cast by name, bypassing the bind table. A name, not an index, because an
 *                  asset reload can renumber moves while the press is queued.
 */
public record CastPress(Ref<EntityStore> caster, AbilityKey ability, @Nullable String bar,
                        int slot, int input, boolean held, @Nullable String state, boolean casts,
                        @Nullable String move)
{
    /** Normalizes {@code ability} so readers never null-check it. */
    public CastPress
    {
        if (ability == null) ability = AbilityKey.NONE;
    }

    public static CastPress ofSlot(Ref<EntityStore> caster, int slot, boolean held) {
        return new CastPress(caster, AbilityKey.NONE, null, slot, Inputs.NONE, held, null, true, null);
    }

    /**
     * Pins the bar too, for a presser that just wrote the slot it presses (the Summons wheel) and must
     * not have a focus change a tick later redirect it.
     */
    public static CastPress ofBarSlot(Ref<EntityStore> caster, @Nullable String bar, int slot, int input,
                                      boolean held) {
        return new CastPress(caster, AbilityKey.NONE, bar, slot, input, held, null, true, null);
    }

    /** Skips loadout and learned gate (a fire staff fires for any wielder); costs and cooldowns still apply. */
    public static CastPress ofAbility(Ref<EntityStore> caster, AbilityKey ability, int slot, boolean held) {
        return new CastPress(caster, ability, null, slot, Inputs.NONE, held, null, true, null);
    }

    public static CastPress ofAbility(Ref<EntityStore> caster, String abilityId, int slot, boolean held) {
        return ofAbility(caster, AbilityKey.of(abilityId), slot, held);
    }

    /**
     * Casts one named move, for a caller with no button (a wheel slice). Normal gates, costs and
     * refusal feedback apply. No slot or input, so keypress binds and press-ordinal combo hints cannot
     * fire from a menu click.
     */
    public static CastPress ofMove(Ref<EntityStore> caster, AbilityKey ability, String move) {
        return new CastPress(caster, ability, null, -1, Inputs.NONE, false, null, true, move);
    }

    public static CastPress ofMove(Ref<EntityStore> caster, String abilityId, String move) {
        return ofMove(caster, AbilityKey.of(abilityId), move);
    }

    /**
     * Arms {@code state} on {@code ability}, then casts if {@code cast}. Queued because the state's
     * {@code OnExit}/{@code OnEnter} need a command buffer that a menu click lacks. {@code cast} false
     * is a selector (switching is the action); true switches and activates like tapping the key.
     */
    public static CastPress ofState(Ref<EntityStore> caster, AbilityKey ability, String state, boolean cast) {
        return new CastPress(caster, ability, null, -1, Inputs.NONE, false, state, cast, null);
    }

    public static CastPress ofState(Ref<EntityStore> caster, String abilityId, String state, boolean cast) {
        return ofState(caster, AbilityKey.of(abilityId), state, cast);
    }

    /** The fixed ability by name, or null when the slot decides. */
    @Nullable
    public String abilityId() {
        return this.ability.isNone() ? null : this.ability.name();
    }

    public boolean isFixed() {
        return !this.ability.isNone();
    }

    public boolean namesMove() {
        return isFixed() && this.move != null && !this.move.isEmpty();
    }

    public boolean arms() {
        return isFixed() && this.state != null && !this.state.isEmpty();
    }
}
