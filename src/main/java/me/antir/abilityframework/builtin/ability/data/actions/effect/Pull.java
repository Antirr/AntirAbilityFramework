package me.antir.abilityframework.builtin.ability.data.actions.effect;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.math.shape.Box;
import com.hypixel.hytale.server.core.modules.entity.component.BoundingBox;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructEntity;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.Fields;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.components.PendingAttach;
import me.antir.abilityframework.components.PulledBy;
import me.antir.abilityframework.systems.PullSystems;
import me.antir.abilityframework.util.VelocityUtil;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Drags a victim to an entity on a deadline: the engine's {@code PullEntityAbility} mechanism with the
 * same dials and defaults, reachable from an ability. Writes a {@link PulledBy} lease that
 * {@link PullSystems.Drag} drives.
 *
 * <pre>
 * { "Pull": { "Toward": "Caster", "Time": 0.8, "Target": "Target" } }
 * { "Pull": { "Toward": "Caster", "Time": 0.5, "Arc": 2.5, "StopRange": 2, "Up": 1.4, "Delay": 0.2 } }
 * { "Pull": { "Toward": "Caster", "Time": 0.9, "MaxWidth": 3, "Stop": false } }
 * { "Pull": { "Toward": "Caster", "Time": 0.4, "Speed": 20, "MinSpeed": 6 } }
 * { "Pull": { "Toward": "Caster", "Time": 0.5, "Inner": 3, "InnerTime": 0.25 } }
 * { "EndPull": { "Target": "Target" } }
 * </pre>
 *
 * <ul>
 * <li>{@code "Time"}: seconds to arrive from any range (the strength dial). Speed is re-solved each
 *     tick as remaining gap / remaining time, so every victim arrives on the same beat.</li>
 * <li>{@code "Speed"} caps (stops a far pull reading as a teleport) and {@code "MinSpeed"} floors
 *     (stops it going soft up close), in blocks/s. When a bound and the clock disagree, the clock
 *     gives way.</li>
 * <li>{@code "Inner"}: radius (to the anchor's origin) inside which {@code "InnerTime"},
 *     {@code "InnerSpeed"}, {@code "InnerMinSpeed"} apply. Read per tick off the lease; crossing in
 *     tightens the deadline, crossing out never loosens it, so a longer {@code InnerTime} is inert.</li>
 * <li>{@code "Toward"}: an entity re-read every tick (in a construct's lists {@code "Caster"} is the
 *     construct).</li>
 * <li>{@code "Arc"}, {@code "StopRange"} (to the victim's edge), {@code "Up"}, {@code "Delay"}
 *     (seconds hooked before the drag), {@code "MaxWidth"} (boss exemption), {@code "Stop"} (zero the
 *     victim on release), {@code "Constructs"}.</li>
 * <li>A rearm on a live drag toward the same anchor refreshes the claim but keeps the clock:
 *     restarting it re-flattens the {@code gap / remaining} profile each pulse and the victim never
 *     arrives. One pull per body; the newest claim wins.</li>
 * <li>Not the engine system as-is: it only attaches from a hit interaction, its step clamp makes the
 *     approach asymptotic ({@link VelocityUtil#pullStep}), and non-NPCs move through the x25
 *     knockback path ({@link VelocityUtil#apply}).</li>
 * <li>The engine's "resist while guarding" is not carried over; filter in the sweep instead.</li>
 * </ul>
 */
public final class Pull implements IAction
{
    public static final Fields<Pull> F = Fields.of(Pull.class, Pull::new)
        .subject("Toward", Subject.Caster)
        .value("Time", 0.4f)
        .optional("Delay")
        .value("Arc", 1.5f)
        .value("StopRange", 1.5f)
        .optional("Up")
        .optional("MaxWidth")
        .optional("MinSpeed")
        .optional("Speed")
        .optional("Inner")
        .optional("InnerTime")
        .optional("InnerSpeed")
        .optional("InnerMinSpeed")
        .bool("Stop", true)
        .bool("Constructs", false)
        .subject("Target", Subject.Target)
        .check((r, out) ->
        {
            if (r.has("Inner") && !r.has("InnerTime") && !r.has("InnerSpeed") && !r.has("InnerMinSpeed"))
                r.error("InnerTime", "an Inner radius needs something to change inside it: InnerTime"
                    + " (the harder clock), InnerSpeed or InnerMinSpeed. A band with no dials is the"
                    + " same pull twice.");

            if (!r.has("Inner") && (r.has("InnerTime") || r.has("InnerSpeed") || r.has("InnerMinSpeed")))
                r.error("Inner", "an Inner dial needs an Inner radius to apply inside; without one"
                    + " there is no band and the dial is never read.");
        });

    private final Subject anchor;
    private final Value time;
    @Nullable
    private final Value delay;
    private final Value arc;
    private final Value stopRange;
    @Nullable
    private final Value up;
    /** 0 for no limit. */
    @Nullable
    private final Value maxWidth;
    @Nullable
    private final Value minSpeed;
    @Nullable
    private final Value maxSpeed;
    @Nullable
    private final Value inner;
    /** Clamped to never exceed {@link #time}. */
    @Nullable
    private final Value innerTime;
    @Nullable
    private final Value innerMaxSpeed;
    @Nullable
    private final Value innerMinSpeed;
    private final boolean stop;

    /**
     * Off by default: a pull writes a {@code Set} every tick, and a construct's motion is owned by its
     * own {@code Move} verbs, so orbs pulling each other knot up and fling off.
     */
    private final boolean constructs;

    /** {@code EndPull}. */
    private final boolean end;

    private final Subject subject;

    private Pull(Fields.Read r)
    {
        this.anchor = r.subject("Toward");
        this.time = r.value("Time");
        this.delay = r.optional("Delay");
        this.arc = r.value("Arc");
        this.stopRange = r.value("StopRange");
        this.up = r.optional("Up");
        this.maxWidth = r.optional("MaxWidth");
        this.minSpeed = r.optional("MinSpeed");
        this.maxSpeed = r.optional("Speed");
        this.inner = r.optional("Inner");
        this.innerTime = r.optional("InnerTime");
        this.innerMaxSpeed = r.optional("InnerSpeed");
        this.innerMinSpeed = r.optional("InnerMinSpeed");
        this.stop = r.bool("Stop");
        this.constructs = r.bool("Constructs");
        this.end = false;
        this.subject = r.subject("Target");
    }

    private Pull(Subject subject)
    {
        this.anchor = Subject.Caster;
        this.time = null;
        this.delay = null;
        this.arc = null;
        this.stopRange = null;
        this.up = null;
        this.maxWidth = null;
        this.minSpeed = null;
        this.maxSpeed = null;
        this.inner = null;
        this.innerTime = null;
        this.innerMaxSpeed = null;
        this.innerMinSpeed = null;
        this.stop = false;
        this.constructs = false;
        this.end = true;
        this.subject = subject;
    }

    // ======================== AUTHORING ========================
    /** {@code EndPull}: drops the claim without zeroing the victim, whatever {@code Stop} said. */
    public static void compileEnd(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.isScalar(body) ? null : Bson.asDoc(body);
        out.emit(new Pull(Subject.of(config, "Target", out, Subject.Target)));
    }

    // ======================== RUNTIME ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> victim = this.subject.resolve(ctx);
        if (victim == null) return;

        if (this.end)
        {
            ctx.getStore().tryRemoveComponent(victim, PulledBy.getComponentType());
            ctx.worked = true;
            return;
        }

        Ref<EntityStore> destination = this.anchor.resolve(ctx);
        if (destination == null) return;

        // By index: Ref does not override equals.
        if (destination.getIndex() == victim.getIndex()) return;

        if (!this.constructs
            && ctx.getComponent(victim, ConstructEntity.getComponentType()) != null) return;

        if (tooWide(ctx, victim)) return;

        // Floor of one tick; a zero Time would be a teleport-shaped launch.
        float seconds = Math.max(0.05f, this.time.get(ctx));
        float hooked = Math.max(0.0f, this.delay == null ? 0.0f : this.delay.get(ctx));

        PulledBy pull = PendingAttach.attach(ctx.getStore(), victim,
            PulledBy.getComponentType(), PulledBy::new, ctx.tick());
        if (pull == null) return;

        // A rearm refreshes the claim, not the clock. Anything but a live drag toward this same
        // anchor starts a fresh drag.
        boolean live = pull.anchor != null && pull.anchor.isValid() && pull.remaining > 0.0f && !pull.holding
            && pull.anchor.getIndex() == destination.getIndex();

        pull.anchor = destination;
        pull.up = this.up == null ? 0.0 : this.up.get(ctx);
        pull.arc = Math.max(0.0f, this.arc.get(ctx));
        pull.stopRange = Math.max(0.0f, this.stopRange.get(ctx));
        pull.minSpeed = this.minSpeed == null ? 0.0f : Math.max(0.0f, this.minSpeed.get(ctx));
        pull.maxSpeed = this.maxSpeed == null ? 0.0f : Math.max(0.0f, this.maxSpeed.get(ctx));
        pull.stopOnRelease = this.stop;

        // Resolved every rearm so a growing construct moves its band. Clamped so the band can only
        // bring an arrival closer.
        pull.inner = this.inner == null ? 0.0f : Math.max(0.0f, this.inner.get(ctx));
        pull.innerTime = this.innerTime == null ? seconds
            : Math.max(0.05f, Math.min(seconds, this.innerTime.get(ctx)));
        pull.innerMaxSpeed = this.innerMaxSpeed == null ? 0.0f : Math.max(0.0f, this.innerMaxSpeed.get(ctx));
        pull.innerMinSpeed = this.innerMinSpeed == null ? 0.0f : Math.max(0.0f, this.innerMinSpeed.get(ctx));

        if (!live)
        {
            pull.delay = hooked;
            pull.time = seconds;
            pull.remaining = seconds;
            pull.timeout = hooked + seconds * (float) VelocityUtil.PULL_TIMEOUT;

            // Seeded by the first dragging tick: the victim can move during the delay.
            pull.initialDistance = 0.0;
        }

        ctx.worked = true;
    }

    private boolean tooWide(AbilityContext ctx, Ref<EntityStore> victim)
    {
        if (this.maxWidth == null) return false;

        float limit = this.maxWidth.get(ctx);
        if (limit <= 0.0f) return false;

        BoundingBox box = ctx.getComponent(victim, BoundingBox.getComponentType());
        if (box == null) return false;

        Box shape = box.getBoundingBox();
        return Math.max(shape.width(), shape.depth()) > limit;
    }
}
