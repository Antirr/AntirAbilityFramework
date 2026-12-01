package me.antir.abilityframework.builtin.ability.data.values.terms;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.MovementDirection;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityCast;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.cast.MoveStates;
import me.antir.abilityframework.builtin.ability.data.values.Stage;
import me.antir.abilityframework.builtin.ability.data.values.Term;

import javax.annotation.Nullable;

/**
 * {@code Moving.<State>} (live movement state of the subject) and {@code Dir.<Direction>} (the
 * direction of the press that started this cast).
 *
 * <pre>
 * "When": "!Moving.Grounded"      only in the air
 * "When": "Dir.Forward"           the press was a forward one
 * </pre>
 *
 * <ul>
 * <li>{@code Dir} is stamped once on the cast: the engine only reports direction on
 *     {@code InteractionSyncData}, so there is no live direction to read.</li>
 * <li>Both are {@link Stage#TICK}, since a bind condition runs before a cast has a scratch.</li>
 * <li>State names come from the same {@link MoveStates} table as the gesture
 *     {@code "Interaction": "Sneaking"}, so the two cannot disagree.</li>
 * </ul>
 */
public final class MoveStateTerm implements Term
{
    public static final Term.Binder MOVING = MoveStateTerm::bindState;
    public static final Term.Binder DIRECTION = MoveStateTerm::bindDirection;

    /** The state bits to test, or 0 for a direction term. */
    private final int mask;
    /** The direction to match, as {@link MovementDirection#getValue()}; -1 for a state term. */
    private final int direction;

    private MoveStateTerm(int mask, int direction)
    {
        this.mask = mask;
        this.direction = direction;
    }

    @Nullable
    private static Term bindState(String args)
    {
        if (args == null || args.isEmpty()) return null;
        // indexOf, not bit: an undeclared state must be a load error, not a freshly minted bit.
        int mask = MoveStates.indexOf(args);
        return mask == 0 ? null : new MoveStateTerm(mask, -1);
    }

    @Nullable
    private static Term bindDirection(String args)
    {
        if (args == null || args.isEmpty()) return null;
        for (MovementDirection candidate : MovementDirection.VALUES)
        {
            if (candidate.name().equalsIgnoreCase(args)) return new MoveStateTerm(0, candidate.getValue());
        }
        return null;
    }

    @Override
    public Stage getStage() {
        return Stage.TICK;
    }

    @Override
    public float value(AbilityContext context, @Nullable Ref<EntityStore> entityRef)
    {
        if (this.mask != 0)
        {
            // The victim in scope when there is one, else the caster.
            Ref<EntityStore> subject = Term.subject(context, true, entityRef);
            return (MoveStates.bits(context.getStore(), subject) & this.mask) != 0 ? 1.0f : 0.0f;
        }

        AbilityCast cast = context.cast();
        return cast != null && cast.direction == this.direction ? 1.0f : 0.0f;
    }

    @Override
    public String toString()
    {
        if (this.mask != 0) return "moving[" + MoveStates.describe(this.mask) + "]";
        return "dir[" + MovementDirection.fromValue(this.direction) + "]";
    }
}
