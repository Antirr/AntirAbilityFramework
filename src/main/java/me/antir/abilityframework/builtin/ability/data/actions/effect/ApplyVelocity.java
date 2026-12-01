package me.antir.abilityframework.builtin.ability.data.actions.effect;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.ChangeVelocityType;
import com.hypixel.hytale.protocol.VelocityThresholdStyle;
import com.hypixel.hytale.server.core.entity.knockback.KnockbackComponent;
import com.hypixel.hytale.server.core.modules.physics.component.Velocity;
import com.hypixel.hytale.server.core.modules.splitvelocity.VelocityConfig;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.Fields;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.sources.Aim;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.constructEntity.Placement;
import me.antir.abilityframework.builtin.ability.data.keys.Keys;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.joml.Vector3d;

import javax.annotation.Nullable;

/**
 * Launches along the caster's aim (a lunge, leap or recoil). {@code Knockback} shoves away from the
 * caster instead.
 *
 * <pre>
 * { "ApplyVelocity": { "Forward": 12, "Up": 4 } }
 * { "ApplyVelocity": { "Forward": 20, "Mode": "Set", "Target": "Caster" } }
 * { "ApplyVelocity": { "Forward": 18, "Flat": true, "Resistance": { "Air": 0.98, "Ground": 0.9 } } }
 * { "ApplyVelocity": { "Right": -14, "Flat": true } }
 * { "ApplyVelocity": { "Forward": 26, "Up": 3, "Aim": "Taken" } }
 * </pre>
 *
 * <ul>
 * <li>{@code "Forward"}/{@code "Up"}/{@code "Right"}: {@link Placement}'s offset frame. {@code Up} is
 *     world up; {@code Right} is always levelled; {@code "Flat"} levels {@code Forward} too.</li>
 * <li>{@code "Aim"}: {@code Live} (default) reads the crosshair when this runs; {@code Taken} reads
 *     what an earlier {@code TakeAim} stored. They differ only behind a wait: use {@code Taken} for a
 *     dash behind a tap/hold settle so it matches its stamped {@code Dir}.</li>
 * <li>{@code "Mode"}: {@code Add} composes with current motion; {@code Set} replaces it. {@code Set}
 *     always queues a zeroing instruction first, because a configured velocity rides the client's
 *     split-velocity overlay and core motion would otherwise carry through.</li>
 * <li>{@code "Resistance"}: the engine {@code VelocityConfig} (per-tick retention, keys
 *     {@code Ground}, {@code GroundMax}, {@code Air}, {@code AirMax}, {@code Threshold},
 *     {@code Style}). For players the client simulates the decay.</li>
 * <li>Writes the physics {@link Velocity} component, not {@code KnockbackComponent}: that one is a
 *     single per-entity lease scaled by knockback resistance, and {@code HackKnockbackValues}
 *     multiplies its horizontal axes by 25. Entities with no {@code Velocity} fall back to it.</li>
 * </ul>
 */
public final class ApplyVelocity implements IAction
{
    @Nullable
    private final Value forward;
    @Nullable
    private final Value up;
    @Nullable
    private final Value right;

    private final boolean flat;
    private final boolean takenAim;
    private final boolean set;

    /** Shared by every launch, never mutated. */
    @Nullable
    private final VelocityConfig resistance;

    private final Subject subject;

    public ApplyVelocity(@Nullable Value forward, @Nullable Value up, @Nullable Value right, boolean flat,
                         boolean takenAim, boolean set, @Nullable VelocityConfig resistance, Subject subject)
    {
        this.forward = forward;
        this.up = up;
        this.right = right;
        this.flat = flat;
        this.takenAim = takenAim;
        this.set = set;
        this.resistance = resistance;
        this.subject = subject;
    }

    // ======================== AUTHORING ========================
    public static final Fields<ApplyVelocity> F = Fields.of(ApplyVelocity.class, ApplyVelocity::create)
        .optional("Forward")
        .optional("Up")
        .optional("Right")
        .bool("Flat", false)
        .word("Mode", "Add", "Set")
        .word("Aim", "Live", "Taken")
        .subject("Target", Subject.Caster)
        .check((r, out) ->
        {
            if (!r.has("Forward") && !r.has("Up") && !r.has("Right"))
                r.error("Forward", "a velocity needs Forward, Up, Right, or any of them");
        });

    @Nullable
    private static ApplyVelocity create(Fields.Read r)
    {
        // Resistance is a nested object with its own enum, so it is read by hand.
        VelocityConfig resistance = resistance(r.body(), r.out());

        return new ApplyVelocity(
            r.optional("Forward"), r.optional("Up"), r.optional("Right"),
            r.bool("Flat"),
            "Taken".equals(r.word("Aim")),
            "Set".equals(r.word("Mode")),
            resistance,
            r.subject("Target"));
    }

    /** Plain numbers, not {@link Value}s: the config is one object shared by every launch. */
    @Nullable
    private static VelocityConfig resistance(@Nullable BsonDocument config, AbilityCompile out)
    {
        BsonDocument authored = Bson.doc(config, "Resistance");
        if (authored == null) return null;

        VelocityConfig resistance = new VelocityConfig();
        if (Bson.has(authored, "Ground")) resistance.setGroundResistance(Bson.f(authored, "Ground", 0.82f));
        if (Bson.has(authored, "GroundMax")) resistance.setGroundResistanceMax(Bson.f(authored, "GroundMax", 0.0f));
        if (Bson.has(authored, "Air")) resistance.setAirResistance(Bson.f(authored, "Air", 0.96f));
        if (Bson.has(authored, "AirMax")) resistance.setAirResistanceMax(Bson.f(authored, "AirMax", 0.0f));
        if (Bson.has(authored, "Threshold")) resistance.setThreshold(Bson.f(authored, "Threshold", 1.0f));

        if (Bson.has(authored, "Style"))
        {
            VelocityThresholdStyle style = Bson.enumOf(VelocityThresholdStyle.class, authored, "Style");
            if (style == null)
            {
                out.error("Resistance.Style", "'" + Bson.str(authored, "Style", "")
                    + "' is not a threshold style");
                return null;
            }
            resistance.setStyle(style);
        }
        return resistance;
    }

    // ======================== RUNTIME ========================
    /**
     * The look an earlier {@code TakeAim} stored, or the live one when none did (no take in the
     * program, a skipped branch, or a construct pulse all read back as zero).
     */
    @Nullable
    private static Vector3d takenAim(AbilityContext ctx)
    {
        double x = ctx.read(Keys.AIM_X, null);
        double y = ctx.read(Keys.AIM_Y, null);
        double z = ctx.read(Keys.AIM_Z, null);
        if (x == 0.0 && y == 0.0 && z == 0.0) return Aim.direction(ctx);

        Vector3d aim = new Vector3d(x, y, z);
        // The keys are ordinary numbers anything may Modify, so the length is not assumed.
        double length = aim.length();
        return length < 1.0e-6 ? Aim.direction(ctx) : aim.div(length);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        if (target == null) return;

        double ahead = this.forward == null ? 0.0 : this.forward.get(ctx);
        double lift = this.up == null ? 0.0 : this.up.get(ctx);
        double side = this.right == null ? 0.0 : this.right.get(ctx);
        if (ahead == 0.0 && lift == 0.0 && side == 0.0) return;

        // Always the caster's aim, even when the subject is someone else.
        Vector3d look = null;
        if (ahead != 0.0 || side != 0.0)
        {
            look = this.takenAim ? takenAim(ctx) : Aim.direction(ctx);
            if (this.flat) look = Placement.level(look);
            // No look: a pure lift still works.
            if (look == null && lift == 0.0) return;
        }

        Vector3d velocity = Placement.shift(new Vector3d(), look, ahead, lift, side);
        ChangeVelocityType type = this.set ? ChangeVelocityType.Set : ChangeVelocityType.Add;

        Velocity physics = ctx.getComponent(target, Velocity.getComponentType());
        if (physics != null)
        {
            // Instructions drain in order, so the zeroing lands before the launch.
            if (this.set) physics.addInstruction(new Vector3d(), null, ChangeVelocityType.Set);
            physics.addInstruction(velocity, this.resistance, type);
            ctx.worked = true;
            return;
        }

        // No physics Velocity: fall back to the knockback lease (its horizontal x25 means the numbers
        // will not match).
        KnockbackComponent knockback = Knockback.lease(ctx, target, velocity, type);
        if (knockback != null) knockback.setVelocityConfig(this.resistance);
    }
}
