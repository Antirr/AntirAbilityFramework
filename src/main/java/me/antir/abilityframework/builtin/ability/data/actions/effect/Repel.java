package me.antir.abilityframework.builtin.ability.data.actions.effect;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.Fields;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.components.PendingAttach;
import me.antir.abilityframework.components.RepelField;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.systems.RepelSystems;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Hangs a keep-out field on an entity: {@code Pull} in reverse. Bodies closing on the carrier slow
 * down through a band and cannot cross an inner wall; anything inside the wall, including somebody
 * the carrier walked into, is put back out. Writes a {@link RepelField} that {@link RepelSystems.Field}
 * drives every tick.
 *
 * <pre>
 * { "Repel": { "Radius": 2, "Outer": 5, "For": 0.6 } }
 * { "Repel": { "Radius": 2, "Outer": 5, "Approach": 6, "Curve": 1.5, "Time": 0.15, "MinSpeed": 3 } }
 * { "WidenRepel": { "By": 1, "Max": 4, "Wrap": true } }
 * { "EndRepel": {} }
 * </pre>
 *
 * <ul>
 * <li>{@code "Radius"}: the wall, to the body's edge. {@code "Outer"}: where the slow band starts;
 *     unwritten or inside the wall means a bare wall.</li>
 * <li>{@code "Approach"}: blocks/s a body may close at the band's rim, falling to 0 at the wall.
 *     {@code "Curve"} shapes the fall (1 linear, higher keeps it loose until near the wall).</li>
 * <li>{@code "Time"}, {@code "MinSpeed"}, {@code "Speed"}: the wall's push, solved as
 *     {@code depth / Time} like a pull and bounded the same way.</li>
 * <li>{@code "For"}: seconds the field lives unless re-armed. Re-arm it from a pulse and it lapses
 *     on its own when the pulse stops. A re-arm keeps any {@code WidenRepel}.</li>
 * <li>{@code "Grow"}: blocks/s a widen eases in at. {@code "SlowFloor"}: a closing player's speed
 *     multiplier at the wall (players are slowed through their movement speed; everything else is held
 *     by position).</li>
 * <li>{@code "Gain"}, {@code "Up"}, {@code "NpcScale"}, {@code "Limit"}, {@code "Constructs"}.</li>
 * </ul>
 */
public final class Repel implements IAction
{
    public static final Fields<Repel> F = Fields.of(Repel.class, Repel::new)
        .value("Radius", 2.0f)
        .optional("Outer")
        .value("Approach", 6.0f)
        .value("Curve", 1.0f)
        .value("Time", 0.15f)
        .optional("MinSpeed")
        .optional("Speed")
        .value("Gain", 0.6f)
        .value("Grow", 3.0f)
        .value("SlowFloor", 0.15f)
        .optional("Up")
        .optional("NpcScale")
        .value("For", 1.0f)
        .value("Limit", 16.0f)
        .bool("Constructs", false)
        .subject("Target", Subject.Caster);

    private final Value wall;
    @Nullable
    private final Value outer;
    private final Value approach;
    private final Value curve;
    private final Value time;
    @Nullable
    private final Value minSpeed;
    @Nullable
    private final Value maxSpeed;
    private final Value gain;
    private final Value grow;
    private final Value slowFloor;
    @Nullable
    private final Value up;
    @Nullable
    private final Value npcScale;
    private final Value seconds;
    private final Value limit;
    private final boolean constructs;

    /** {@code EndRepel}. */
    private final boolean end;

    private final Subject subject;

    private Repel(Fields.Read r)
    {
        this.wall = r.value("Radius");
        this.outer = r.optional("Outer");
        this.approach = r.value("Approach");
        this.curve = r.value("Curve");
        this.time = r.value("Time");
        this.minSpeed = r.optional("MinSpeed");
        this.maxSpeed = r.optional("Speed");
        this.gain = r.value("Gain");
        this.grow = r.value("Grow");
        this.slowFloor = r.value("SlowFloor");
        this.up = r.optional("Up");
        this.npcScale = r.optional("NpcScale");
        this.seconds = r.value("For");
        this.limit = r.value("Limit");
        this.constructs = r.bool("Constructs");
        this.end = false;
        this.subject = r.subject("Target");
    }

    private Repel(Subject subject)
    {
        this.wall = null;
        this.outer = null;
        this.approach = null;
        this.curve = null;
        this.time = null;
        this.minSpeed = null;
        this.maxSpeed = null;
        this.gain = null;
        this.grow = null;
        this.slowFloor = null;
        this.up = null;
        this.npcScale = null;
        this.seconds = null;
        this.limit = null;
        this.constructs = false;
        this.end = true;
        this.subject = subject;
    }

    // ======================== AUTHORING ========================
    /** {@code EndRepel}: takes the field off now rather than letting it lapse. */
    public static void compileEnd(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.isScalar(body) ? null : Bson.asDoc(body);
        out.emit(new Repel(Subject.of(config, "Target", out, Subject.Caster)));
    }

    // ======================== RUNTIME ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> carrier = this.subject.resolve(ctx);
        if (carrier == null) return;

        if (this.end)
        {
            ctx.getStore().tryRemoveComponent(carrier, RepelField.getComponentType());
            ctx.worked = true;
            return;
        }

        RepelField field = PendingAttach.attach(ctx.getStore(), carrier,
            RepelField.getComponentType(), RepelField::new, ctx.tick());
        if (field == null) return;

        field.wall = Math.max(0.0f, this.wall.get(ctx));
        field.outer = this.outer == null ? 0.0f : Math.max(0.0f, this.outer.get(ctx));
        field.approach = Math.max(0.0f, this.approach.get(ctx));
        field.curve = Math.max(0.05f, this.curve.get(ctx));
        field.time = Math.max(0.05f, this.time.get(ctx));
        field.minSpeed = this.minSpeed == null ? 0.0f : Math.max(0.0f, this.minSpeed.get(ctx));
        field.maxSpeed = this.maxSpeed == null ? 0.0f : Math.max(0.0f, this.maxSpeed.get(ctx));
        field.gain = Math.max(0.05f, Math.min(1.0f, this.gain.get(ctx)));
        field.grow = Math.max(0.1f, this.grow.get(ctx));
        field.slowFloor = Math.max(0.0f, Math.min(1.0f, this.slowFloor.get(ctx)));
        field.up = this.up == null ? 0.0 : this.up.get(ctx);
        field.npcScale = this.npcScale == null ? 0.0 : Math.max(0.0f, this.npcScale.get(ctx));
        field.limit = Math.max(1, Math.round(this.limit.get(ctx)));
        field.constructs = this.constructs;
        field.expiresTick = ctx.tick() + Math.max(1, ctx.ticks(Math.max(0.05f, this.seconds.get(ctx))));

        ctx.worked = true;
    }

    // ======================== WIDEN ========================
    /**
     * {@code WidenRepel}: grows a standing field by {@code By} blocks, up to {@code Max} extra. With
     * {@code Wrap} a press at the cap goes back to the base size, so one button cycles the reach.
     * A negative {@code By} narrows. Refuses (does not work) when there is no field to widen.
     */
    public static final class WidenRepel implements IAction
    {
        public static final Fields<WidenRepel> F = Fields.of(WidenRepel.class, WidenRepel::new)
            .value("By", 1.0f)
            .value("Max", 3.0f)
            .bool("Wrap", false)
            .subject("Target", Subject.Caster);

        private final Value by;
        private final Value max;
        private final boolean wrap;
        private final Subject subject;

        private WidenRepel(Fields.Read r)
        {
            this.by = r.value("By");
            this.max = r.value("Max");
            this.wrap = r.bool("Wrap");
            this.subject = r.subject("Target");
        }

        @Override
        public void execute(AbilityContext ctx)
        {
            if (ctx.probing) return;

            Ref<EntityStore> carrier = this.subject.resolve(ctx);
            if (carrier == null) return;

            RepelField field = ctx.getComponent(carrier, RepelField.getComponentType());
            if (field == null) return;

            float cap = Math.max(0.0f, this.max.get(ctx));
            float step = this.by.get(ctx);

            float next;
            if (this.wrap && step > 0.0f && field.widenTarget >= cap - 1.0e-3f) next = 0.0f;
            else if (this.wrap && step < 0.0f && field.widenTarget <= 1.0e-3f) next = cap;
            else next = Math.max(0.0f, Math.min(cap, field.widenTarget + step));

            // The target only: the system walks the live radius to it at Grow blocks a second.
            field.widenTarget = next;
            ctx.worked = true;
        }
    }
}
