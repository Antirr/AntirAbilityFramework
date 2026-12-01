package me.antir.abilityframework.builtin.ability.data.actions.visual;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.Color;
import com.hypixel.hytale.protocol.Direction;
import com.hypixel.hytale.protocol.Position;
import com.hypixel.hytale.protocol.packets.world.SpawnParticleSystem;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.fx.Audience;
import me.antir.abilityframework.builtin.ability.data.fx.Fx;
import me.antir.abilityframework.builtin.ability.data.fx.Particles;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.constructEntity.Placement;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;
import org.joml.Vector3d;

import javax.annotation.Nullable;

/**
 * Puts a particle system in the world at a point. Works on any entity or coordinate, so a following
 * aura is this re-spawned each pulse rather than {@link AttachParticle}.
 *
 * <pre>
 * { "SpawnParticle": "Vfx_Fire_Burst" }
 * { "SpawnParticle": { "Particle": "Vfx_Fire_Burst", "At": { "Look": { "Range": 12 } },
 *                      "Scale": "1 + 0.3 * $Charge", "Colour": "#66CCFF", "Seconds": 2 } }
 * { "SpawnParticle": { "Particle": "Vfx_Cone", "Aimed": true, "Pitch": -15 } }
 * { "SpawnParticle": { "Particle": "Vfx_Muzzle", "Audience": "FirstPerson",
 *                      "At": { "Offset": { "Up": 1.5, "Forward": 0.6 } } } }
 * </pre>
 *
 * <ul>
 * <li>{@code "At"}: a {@code Placement}; absent, it follows {@code "Target"}.
 *     {@code "Audience"} (see {@link Audience}) is who sees it, relative to {@code Target}.</li>
 * <li>{@code "Yaw"}/{@code "Pitch"}/{@code "Roll"}: degrees, converted to the packet's radians.
 *     {@code "Aimed"} starts from the caster's head.</li>
 * <li>The packet carries the id as a string, so the compile check is advisory (a system that loads
 *     later still works).</li>
 * </ul>
 */
public final class SpawnParticle implements IAction
{
    private final String particleId;
    private final Placement at;
    @Nullable
    private final Value scale;
    @Nullable
    private final Color colour;
    @Nullable
    private final Value seconds;
    @Nullable
    private final Value yaw;
    @Nullable
    private final Value pitch;
    @Nullable
    private final Value roll;
    private final boolean aimed;
    private final Audience audience;
    private final Subject subject;
    @Nullable
    private final Value range;

    public SpawnParticle(String particleId, Placement at, @Nullable Value scale, @Nullable Color colour,
                         @Nullable Value seconds, @Nullable Value yaw, @Nullable Value pitch,
                         @Nullable Value roll, boolean aimed, Audience audience, Subject subject,
                         @Nullable Value range)
    {
        this.particleId = particleId;
        this.at = at;
        this.scale = scale;
        this.colour = colour;
        this.seconds = seconds;
        this.yaw = yaw;
        this.pitch = pitch;
        this.roll = roll;
        this.aimed = aimed;
        this.audience = audience;
        this.subject = subject;
        this.range = range;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String id = Bson.isScalar(body) ? Bson.asString(body) : Bson.str(config, "Particle", "");
        if (id == null || id.isEmpty())
        {
            out.error("Particle", "a spawned particle names the particle system");
            return;
        }
        if (!Particles.known(id))
        {
            out.error("Particle", "'" + id + "' is not a particle system");
            return;
        }

        Subject subject = Subject.of(config, "Target", out, Subject.Caster);
        Audience audience = Audience.of(config, "Audience", out, Audience.All);

        out.emit(new SpawnParticle(id, at(config, subject, out),
            Bson.has(config, "Scale") ? out.value(Bson.get(config, "Scale"), "SpawnParticle.Scale", 1.0f) : null,
            Particles.colour(config, out),
            Bson.has(config, "Seconds") ? out.value(Bson.get(config, "Seconds"), "SpawnParticle.Seconds", 0.0f) : null,
            Bson.has(config, "Yaw") ? out.value(Bson.get(config, "Yaw"), "SpawnParticle.Yaw", 0.0f) : null,
            Bson.has(config, "Pitch") ? out.value(Bson.get(config, "Pitch"), "SpawnParticle.Pitch", 0.0f) : null,
            Bson.has(config, "Roll") ? out.value(Bson.get(config, "Roll"), "SpawnParticle.Roll", 0.0f) : null,
            Bson.bool(config, "Aimed", false),
            audience, subject,
            Bson.has(config, "Range") ? out.value(Bson.get(config, "Range"), "SpawnParticle.Range", 0.0f) : null));
    }

    /** The authored {@code "At"}, else follow the subject (the caster unless it is Target). Shared by the visual verbs. */
    static Placement at(@Nullable BsonDocument config, Subject subject, AbilityCompile out)
    {
        if (Bson.has(config, "At")) return Placement.compile(Bson.get(config, "At"), out);
        return subject == Subject.Target ? Placement.TARGET : Placement.CASTER;
    }

    // ======================== EXECUTION ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Vector3d where = this.at.resolve(ctx);
        if (where == null) return;

        Ref<EntityStore> who = this.subject.resolve(ctx);
        // Self with no subject reaches nobody (Others with no subject is All).
        if (who == null && this.audience == Audience.Self) return;

        SpawnParticleSystem packet = new SpawnParticleSystem(this.particleId, null,
            new Position(where.x, where.y, where.z),
            rotation(ctx),
            this.scale != null ? this.scale.get(ctx) : 1.0f,
            this.colour,
            this.seconds != null ? Math.max(0.0f, this.seconds.get(ctx)) : 0.0f);

        Fx.send(ctx, who, this.audience, where, this.range != null ? this.range.get(ctx) : 0.0, packet);
    }

    /** Radians, or null (smaller on the wire) when there is no rotation. */
    @Nullable
    private Direction rotation(AbilityContext ctx)
    {
        float y = 0.0f;
        float p = 0.0f;
        float r = 0.0f;

        if (this.aimed)
        {
            HeadRotation head = ctx.getComponent(ctx.getCasterRef(), HeadRotation.getComponentType());
            if (head != null)
            {
                Rotation3f look = head.getRotation();
                y = look.yaw();
                p = look.pitch();
                r = look.roll();
            }
        }

        if (this.yaw != null) y += (float) Math.toRadians(this.yaw.get(ctx));
        if (this.pitch != null) p += (float) Math.toRadians(this.pitch.get(ctx));
        if (this.roll != null) r += (float) Math.toRadians(this.roll.get(ctx));

        return y == 0.0f && p == 0.0f && r == 0.0f ? null : new Direction(y, p, r);
    }
}
