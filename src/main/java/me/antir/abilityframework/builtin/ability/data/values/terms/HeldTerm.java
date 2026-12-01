package me.antir.abilityframework.builtin.ability.data.values.terms;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityRefs;
import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructEntity;
import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructMotion;
import me.antir.abilityframework.builtin.ability.data.keys.ChargeGroups;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.values.Stage;
import me.antir.abilityframework.builtin.ability.data.values.Term;

import javax.annotation.Nullable;

/**
 * Reads what the caster holds under a held-ref key.
 *
 * <pre>
 * "Held.Controlled"                   1 while something is held under the key
 * "Held.Controlled.Speed"             its speed in blocks/second (throw vs drop on release)
 * "Held.Compressed_Blood.Count"       how many rows are filed under the key
 * "Held.Controlled.Charge"            steps of the asker's charge group standing in it
 * "Held.Controlled.Life"              seconds of lifetime left; 0 when it has none
 * </pre>
 *
 * <ul>
 * <li>Refs are validated when read, so a construct that expired or was destroyed stops counting as
 *     held immediately, with no death hook.</li>
 * <li>{@code Count} reads the owner's rows (the same ones {@code Spawn}'s cap, {@code Dismiss} and
 *     {@code Tell} use), not a world sweep, so a guard cannot disagree with them.</li>
 * <li>{@link Stage#TICK}: a grab or throw changes the answer within a cast.</li>
 * </ul>
 */
public final class HeldTerm implements Term
{
    private static final int PRESENT = 0;
    private static final int SPEED = 1;
    private static final int COUNT = 2;
    private static final int CHARGE = 3;
    private static final int LIFE = 4;

    /** Authored suffix per question, indexed by the constants above. */
    private static final String[] SUFFIXES = { "", "Speed", "Count", "Charge", "Life" };

    public static final Term.Binder BINDER = HeldTerm::bind;

    private final int key;
    private final int question;

    private HeldTerm(int key, int question)
    {
        this.key = key;
        this.question = question;
    }

    @Nullable
    private static Term bind(String args)
    {
        if (args == null || args.isEmpty()) return null;

        int question = PRESENT;
        String key = args;

        int dot = args.lastIndexOf('.');
        if (dot > 0)
        {
            String tail = args.substring(dot + 1);
            for (int suffix = SPEED; suffix < SUFFIXES.length; suffix++)
            {
                if (!SUFFIXES[suffix].equals(tail)) continue;
                question = suffix;
                key = args.substring(0, dot);
                break;
            }
        }
        // Interned, not looked up: the guard may compile before the move that first holds the key.
        return new HeldTerm(AbilityRefs.KEYS.intern(key), question);
    }

    @Override
    public Stage getStage() {
        return Stage.TICK;
    }

    @Override
    public float value(AbilityContext context, @Nullable Ref<EntityStore> entityRef)
    {
        AbilityRefs refs = context.getComponent(context.getCasterRef(), AbilityRefs.getComponentType());
        if (refs == null) return 0.0f;

        if (this.question == COUNT) return refs.count(this.key, context.tick());

        Ref<EntityStore> held = refs.get(this.key, context.tick());
        if (held == null) return 0.0f;
        if (this.question == PRESENT) return 1.0f;

        // Through the sentinel: the same number a chant "Into" this ref wrote.
        if (this.question == CHARGE) return context.read(ChargeGroups.CHARGE, held);

        if (this.question == LIFE)
        {
            ConstructEntity construct = context.getStore()
                .getComponent(held, ConstructEntity.getComponentType());
            if (construct == null) return 0.0f;
            float left = construct.secondsLeft(context.tick(), context.tps());
            // No lifetime reads zero, not infinity.
            return Float.isInfinite(left) ? 0.0f : left;
        }

        ConstructMotion motion = context.getComponent(held, ConstructMotion.getComponentType());
        if (motion == null) return 0.0f;

        double speed = motion.vx * motion.vx + motion.vy * motion.vy + motion.vz * motion.vz;
        return speed <= 0.0 ? 0.0f : (float) Math.sqrt(speed);
    }

    @Override
    public String toString() {
        return "held[" + AbilityRefs.KEYS.name(this.key)
            + (this.question == PRESENT ? "" : "." + SUFFIXES[this.question]) + "]";
    }
}
