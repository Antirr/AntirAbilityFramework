package me.antir.abilityframework.builtin.ability.data.actions.combat;

import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.Fields;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.builtin.ability.systems.CombatMarkerDebug;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Opens a parry window, or closes one.
 *
 * <pre>
 * { "Parry": 0.2 }
 * { "Parry": { "Seconds": "0.2 + 0.02 * Level", "Angle": 70 } }
 * { "Parry": { "Seconds": "0.12 + 0.08 * Cooldown.Charges.ParryFatigue",
 *              "Exposes": "Exposed", "Riposte": "Riposte", "Grace": 0.2 } }
 * { "EndParry": true }
 * </pre>
 *
 * The deflect window written in front of a {@code Guard} in the same move. Every number is a
 * {@link Value} resolved per cast (unlike an {@code AddComponent} body) and reachable by modifiers
 * as {@code Parry.Seconds}, {@code Parry.Angle} and so on.
 *
 * <ul>
 * <li>The value layer is linear (no clamp); a charge count read after the spend is already bounded
 *     by its pool, which is what the fatigue form relies on.</li>
 * <li>Put {@code EndParry} in {@code Finally} for a release sooner than the window closes.</li>
 * <li>{@code InterruptSelf} rests at false: the cast holding the guard up must survive a successful
 *     deflect.</li>
 * <li>No feedback fields: a landed deflect raises {@code Parried} (attacker seeded, {@code Amount},
 *     {@code Timing}). Posture cost goes through {@code ParryModifiers}.</li>
 * </ul>
 *
 * @see me.antir.abilityframework.builtin.ability.components.markers.combat.Parry
 * @see me.antir.abilityframework.builtin.ability.api.combat.ParryModifier
 */
public final class Parry implements IAction
{
    // The marker class shares this name, so it is fully qualified at every use.
    public static final Fields<Parry> F = Fields.of(Parry.class, Parry::create)
        .value("Seconds", 0.2f)
        .value("Angle", 70.0f)
        .str("Exposes", "")
        .value("ExposeSeconds", 2.0f)
        .str("Clears", "")
        .str("Riposte", "")
        .value("RiposteSeconds", 0.45f)
        .value("Grace", 0.0f)
        .bool("InterruptSelf", false)
        .bool("InterruptAttacker", true)
        .subject("Target", Subject.Caster);

    private final Value seconds;
    private final Value angle;
    private final Value exposeSeconds;
    private final Value riposteSeconds;
    private final Value grace;
    private final String exposes;
    private final String clears;
    private final String riposte;
    private final boolean interruptSelf;
    private final boolean interruptAttacker;
    private final Subject subject;

    /** True for {@code EndParry}. */
    private final boolean close;

    private Parry(Value seconds, Value angle, Value exposeSeconds, Value riposteSeconds, Value grace,
                  String exposes, String clears, String riposte,
                  boolean interruptSelf, boolean interruptAttacker, Subject subject, boolean close)
    {
        this.seconds = seconds;
        this.angle = angle;
        this.exposeSeconds = exposeSeconds;
        this.riposteSeconds = riposteSeconds;
        this.grace = grace;
        this.exposes = exposes;
        this.clears = clears;
        this.riposte = riposte;
        this.interruptSelf = interruptSelf;
        this.interruptAttacker = interruptAttacker;
        this.subject = subject;
        this.close = close;
    }

    private static Parry create(Fields.Read r)
    {
        return new Parry(r.value("Seconds"), r.value("Angle"), r.value("ExposeSeconds"),
            r.value("RiposteSeconds"), r.value("Grace"),
            r.str("Exposes"), r.str("Clears"), r.str("Riposte"),
            r.bool("InterruptSelf"), r.bool("InterruptAttacker"), r.subject("Target"), false);
    }

    /**
     * {@code { "EndParry": true }}, or {@code { "EndParry": { "Target": "Target" } }}. Not
     * {@link Fields}-declared, so it interns none of the opening's numbers.
     */
    public static void compileEnd(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        out.emit(new Parry(null, null, null, null, null, "", "", "", false, false,
            CombatMarks.endSubject(body, out), true));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        CombatMarks.apply(ctx, this.subject,
            me.antir.abilityframework.builtin.ability.components.markers.combat.Parry::getComponentType, this.close,
            () -> open(ctx));
    }

    @Nullable
    private me.antir.abilityframework.builtin.ability.components.markers.combat.Parry open(AbilityContext ctx)
    {
        float window = this.seconds.get(ctx);

        // Logged because a zero window returns silently below, indistinguishable from never running.
        if (CombatMarkerDebug.enabled())
            CombatMarkerDebug.log("parry verb: window " + String.format("%.3f", window) + "s"
                + (window <= 0.0f ? " -> NOTHING OPENED" : " -> opening, arc " + this.angle.get(ctx)));

        // A bottomed-out fatigue expression; open nothing and leave any existing window alone.
        if (window <= 0.0f) return null;

        return me.antir.abilityframework.builtin.ability.components.markers.combat.Parry.opened(
            window, this.angle.get(ctx), this.exposes, this.exposeSeconds.get(ctx), this.clears,
            this.riposte, this.riposteSeconds.get(ctx), this.grace.get(ctx),
            this.interruptSelf, this.interruptAttacker);
    }
}
