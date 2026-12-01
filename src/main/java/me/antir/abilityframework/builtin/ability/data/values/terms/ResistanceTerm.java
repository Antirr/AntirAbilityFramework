package me.antir.abilityframework.builtin.ability.data.values.terms;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.values.Stage;
import me.antir.abilityframework.builtin.ability.data.values.Term;
import me.antir.abilityframework.data.combat.DamageChannel;
import me.antir.abilityframework.data.combat.DamageComposition;
import me.antir.abilityframework.data.combat.DamageProfile;

import javax.annotation.Nullable;

/**
 * {@code Resist.[Target.]<Cause>}: how hardened the subject is against a {@code DamageCause}, 0 to 1.
 * The defence twin of {@link ChannelStrengthTerm} (defence keys on cause, offence on channel).
 *
 * <pre>
 * "Stacks": "40 * (1 - Resist.Target.Fire)"
 * </pre>
 *
 * <ul>
 * <li>Reads only the {@code DamageProfile}'s relative mitigations, not flat grants.</li>
 * <li>A cause answers for its family (an {@code Elemental} grant shows in {@code Fire}), and every
 *     grant counts regardless of channel scope.</li>
 * <li>An unknown cause reads 0, indistinguishable from no mitigation.</li>
 * </ul>
 */
public final class ResistanceTerm implements Term
{
    private static final String TARGET_PREFIX = "Target.";

    public static final Term.Binder BINDER = ResistanceTerm::bind;

    private final boolean readTarget;
    private final String causeId;

    /** Resolved on first use, not at bind: the cause store loads after abilities link. */
    private int causeIndex = DamageComposition.ABSENT;
    private boolean resolved;

    private ResistanceTerm(boolean readTarget, String causeId)
    {
        this.readTarget = readTarget;
        this.causeId = causeId;
    }

    @Nullable
    private static Term bind(String args)
    {
        if (args == null || args.isEmpty()) return null;

        boolean readTarget = args.startsWith(TARGET_PREFIX);
        String id = readTarget ? args.substring(TARGET_PREFIX.length()) : args;
        return id.isEmpty() ? null : new ResistanceTerm(readTarget, id);
    }

    @Override
    public Stage getStage() {
        return this.readTarget ? Stage.TARGET : Stage.TICK;
    }

    @Override
    public float value(AbilityContext context, @Nullable Ref<EntityStore> entityRef)
    {
        if (!resolved)
        {
            causeIndex = DamageComposition.indexOf(causeId);
            resolved = true;
        }
        if (causeIndex == DamageComposition.ABSENT) return 0.0f;

        Ref<EntityStore> subject = readTarget
            ? (entityRef != null && entityRef.isValid() ? entityRef : null)
            : context.getCasterRef();
        ComponentAccessor<EntityStore> accessor = context.getStore();
        if (subject == null || !subject.isValid() || accessor == null) return 0.0f;

        return DamageProfile.resistanceOf(accessor, subject, causeIndex, DamageChannel.ABSENT);
    }
}
