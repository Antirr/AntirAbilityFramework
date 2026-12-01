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
 * Makes the caster's swing one a defence does not fully answer.
 *
 * <pre>
 * { "Perilous": 0.8 }                                              // unblockable AND undeflectable
 * { "Perilous": { "Seconds": "@Windup", "Parryable": true } }       // a heavy: deflect it or wear it
 * { "Perilous": { "Seconds": 0.8, "Guardable": true, "Pierce": 0.6 } }
 * { "Perilous": { "Seconds": 0.8, "Guardable": true, "Breaks": true } }
 * { "EndPerilous": true }
 * </pre>
 *
 * Decides whether a defender's {@code Guard} or {@code Parry} may answer the caster's swing.
 *
 * <ul>
 * <li>Place it before the wind-up so the tell and the danger begin together, and put
 *     {@code EndPerilous} in {@code Finally} so an interrupted attacker stops being dangerous.</li>
 * <li>{@code Parryable} and {@code Guardable} rest at false: a bare {@code { "Perilous": 0.8 }} is
 *     the grab nothing answers.</li>
 * </ul>
 *
 * @see me.antir.abilityframework.builtin.ability.components.markers.combat.Perilous
 */
public final class Perilous implements IAction
{
    // The marker class shares this name, so it is fully qualified at every use.
    public static final Fields<Perilous> F = Fields.of(Perilous.class, Perilous::create)
        .value("Seconds", 0.6f)
        .bool("Parryable", false)
        .bool("Guardable", false)
        .value("Pierce", 0.0f)
        .bool("Breaks", false)
        .subject("Target", Subject.Caster);

    private final Value seconds;
    private final Value pierce;
    private final boolean parryable;
    private final boolean guardable;
    private final boolean breaks;
    private final Subject subject;

    /** True for {@code EndPerilous}. */
    private final boolean drop;

    private Perilous(Value seconds, Value pierce, boolean parryable, boolean guardable, boolean breaks,
                     Subject subject, boolean drop)
    {
        this.seconds = seconds;
        this.pierce = pierce;
        this.parryable = parryable;
        this.guardable = guardable;
        this.breaks = breaks;
        this.subject = subject;
        this.drop = drop;
    }

    private static Perilous create(Fields.Read r)
    {
        return new Perilous(r.value("Seconds"), r.value("Pierce"), r.bool("Parryable"),
            r.bool("Guardable"), r.bool("Breaks"), r.subject("Target"), false);
    }

    /** {@code { "EndPerilous": true }}, or {@code { "EndPerilous": { "Target": "Target" } }}. */
    public static void compileEnd(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        out.emit(new Perilous(null, null, false, false, false, CombatMarks.endSubject(body, out), true));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        CombatMarks.apply(ctx, this.subject,
            me.antir.abilityframework.builtin.ability.components.markers.combat.Perilous::getComponentType, this.drop,
            () ->
            {
                float window = this.seconds.get(ctx);
                return window <= 0.0f ? null
                    : me.antir.abilityframework.builtin.ability.components.markers.combat.Perilous.raised(
                        window, this.parryable, this.guardable, this.pierce.get(ctx), this.breaks);
            });
    }
}
