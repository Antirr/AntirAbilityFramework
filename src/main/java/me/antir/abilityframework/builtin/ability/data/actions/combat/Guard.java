package me.antir.abilityframework.builtin.ability.data.actions.combat;

import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.Fields;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Puts a guard up, or takes it down.
 *
 * <pre>
 * { "Guard": 0.5 }
 * { "Guard": { "Amount": "0.5 - 0.02 * Level", "Angle": 90, "StaminaPerHit": 6 } }
 * { "Guard": { "Mode": "Subtract", "Amount": "4 + Attribute.Toughness", "Target": "Target" } }
 * { "EndGuard": true }
 * </pre>
 *
 * The ability-side half of the native {@code Wielding} interaction. Unlike an {@code AddComponent}
 * body (decoded once at load), every number here is a {@link Value} resolved per cast and reachable by
 * modifiers.
 *
 * <ul>
 * <li>Raise it in front of a hold and put {@code EndGuard} in the move's {@code Finally}, which runs on
 *     every exit path.</li>
 * <li>The hold should be {@code Interruptable: false}: a guarded hit still reaches the interrupt
 *     system with a non-zero amount.</li>
 * <li>No feedback fields: a guard that answers a hit raises {@code Blocked} or {@code GuardBroken}, and
 *     an authored mark reacts to it.</li>
 * </ul>
 *
 * @see me.antir.abilityframework.builtin.ability.api.combat.GuardModifier
 */
public final class Guard implements IAction
{
    // The marker class shares this name, so it is fully qualified at every use.
    public static final Fields<Guard> F = Fields.of(Guard.class, Guard::create)
        .value("Amount", 0.5f)
        .word("Mode", "Multiply", "Subtract", "Set", "Cap")
        .value("Angle", 100.0f)
        .value("StaminaPerHit", 0.0f)
        .str("Stat", "Stamina")
        .subject("Target", Subject.Caster);

    private final Value amount;
    private final Value angle;
    private final Value staminaPerHit;
    private final me.antir.abilityframework.builtin.ability.components.markers.combat.Guard.Mode mode;
    private final String stat;
    private final Subject subject;

    /** True for {@code EndGuard}. */
    private final boolean drop;

    private Guard(Value amount, Value angle, Value staminaPerHit,
                  me.antir.abilityframework.builtin.ability.components.markers.combat.Guard.Mode mode,
                  String stat, Subject subject, boolean drop)
    {
        this.amount = amount;
        this.angle = angle;
        this.staminaPerHit = staminaPerHit;
        this.mode = mode;
        this.stat = stat;
        this.subject = subject;
        this.drop = drop;
    }

    private static Guard create(Fields.Read r)
    {
        return new Guard(r.value("Amount"), r.value("Angle"), r.value("StaminaPerHit"),
            me.antir.abilityframework.builtin.ability.components.markers.combat.Guard.Mode.of(
                r.word("Mode"),
                me.antir.abilityframework.builtin.ability.components.markers.combat.Guard.Mode.Multiply),
            r.str("Stat"), r.subject("Target"), false);
    }

    /**
     * {@code { "EndGuard": true }}, or {@code { "EndGuard": { "Target": "Target" } }}. Not
     * {@link Fields}-declared, so it interns none of the raise's numbers.
     */
    public static void compileEnd(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        out.emit(new Guard(null, null, null, null, "", CombatMarks.endSubject(body, out), true));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        CombatMarks.apply(ctx, this.subject,
            me.antir.abilityframework.builtin.ability.components.markers.combat.Guard::getComponentType, this.drop,
            () -> me.antir.abilityframework.builtin.ability.components.markers.combat.Guard.raised(
                this.mode, this.amount.get(ctx), this.angle.get(ctx), this.staminaPerHit.get(ctx), this.stat));
    }
}
