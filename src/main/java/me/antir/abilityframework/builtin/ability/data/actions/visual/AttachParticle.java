package me.antir.abilityframework.builtin.ability.data.actions.visual;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.Color;
import com.hypixel.hytale.protocol.Direction;
import com.hypixel.hytale.protocol.EntityPart;
import com.hypixel.hytale.protocol.ModelParticle;
import com.hypixel.hytale.protocol.packets.entities.SpawnModelParticles;
import com.hypixel.hytale.server.core.modules.entity.tracker.NetworkId;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.fx.Audience;
import me.antir.abilityframework.builtin.ability.data.fx.Fx;
import me.antir.abilityframework.builtin.ability.data.fx.Particles;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;
import org.joml.Vector3d;
import org.joml.Vector3f;

import javax.annotation.Nullable;

/**
 * Mounts a particle system on an entity's model so it rides the animation ({@link SpawnParticle}
 * places one in the world). Also registered as {@code Trail}, defaulting to the held weapon.
 *
 * <pre>
 * { "AttachParticle": { "Particle": "Vfx_Hand_Glow", "Bone": "R-Hand" } }
 * { "AttachParticle": { "Particle": "Vfx_Sword_Trail", "Part": "PrimaryItem", "Bone": "Handle",
 *                       "Colour": "#33CCFF", "Audience": "ThirdPerson" } }
 * { "AttachParticle": { "Particle": "Vfx_Burn", "Target": "Target", "Detached": true,
 *                       "Offset": { "Y": 0.8 }, "Roll": 90 } }
 * </pre>
 *
 * <ul>
 * <li>{@code "Part"}: {@code Self} (default), {@code PrimaryItem} or {@code SecondaryItem};
 *     {@code "Bone"} names a node on it.</li>
 * <li>{@code "Detached"}: freeze at the spawn pose instead of following.</li>
 * <li>A first-person player does not see their own model, so a two-sided effect is
 *     {@code Audience: ThirdPerson} here plus a {@link SpawnParticle} with
 *     {@code Audience: FirstPerson} at the eye (the engine's {@code Particles} /
 *     {@code FirstPersonParticles} split).</li>
 * <li>{@code "ClearOnRemove"} is not a stop: it makes emitted particles vanish when the owning
 *     entity is removed. Stop a live system with {@link StopParticle}.</li>
 * <li>{@code "Yaw"}/{@code "Pitch"}/{@code "Roll"} are degrees, as on {@code SpawnParticle}.</li>
 * </ul>
 */
public final class AttachParticle implements IAction
{
    private final String particleId;
    private final EntityPart part;
    @Nullable
    private final String bone;
    @Nullable
    private final Value scale;
    @Nullable
    private final Color colour;
    @Nullable
    private final Value offsetX;
    @Nullable
    private final Value offsetY;
    @Nullable
    private final Value offsetZ;
    @Nullable
    private final Value yaw;
    @Nullable
    private final Value pitch;
    @Nullable
    private final Value roll;
    private final boolean detached;
    private final boolean clearOnRemove;
    private final Audience audience;
    private final Subject subject;
    @Nullable
    private final Value range;

    public AttachParticle(String particleId, EntityPart part, @Nullable String bone, @Nullable Value scale,
                          @Nullable Color colour, @Nullable Value offsetX, @Nullable Value offsetY,
                          @Nullable Value offsetZ, @Nullable Value yaw, @Nullable Value pitch,
                          @Nullable Value roll, boolean detached, boolean clearOnRemove,
                          Audience audience, Subject subject, @Nullable Value range)
    {
        this.particleId = particleId;
        this.part = part;
        this.bone = bone;
        this.scale = scale;
        this.colour = colour;
        this.offsetX = offsetX;
        this.offsetY = offsetY;
        this.offsetZ = offsetZ;
        this.yaw = yaw;
        this.pitch = pitch;
        this.roll = roll;
        this.detached = detached;
        this.clearOnRemove = clearOnRemove;
        this.audience = audience;
        this.subject = subject;
        this.range = range;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        read(body, out, "AttachParticle", EntityPart.Self);
    }

    /**
     * {@code Trail}: a trail-shaped particle system on the weapon. Not the engine's ribbon
     * {@code Trail}, which only travels inside model/item assets or an interaction's {@code Effects}
     * (no standalone packet); for that, fire a {@code RootInteraction} with {@code RunInteraction}.
     */
    public static void compileTrail(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        read(body, out, "Trail", EntityPart.PrimaryItem);
    }

    /** @param verb the authored spelling, for error names */
    private static void read(@Nullable BsonValue body, AbilityCompile out, String verb, EntityPart defaultPart)
    {
        BsonDocument config = Bson.asDoc(body);
        String id = Bson.isScalar(body) ? Bson.asString(body) : Bson.str(config, "Particle", "");
        if (id == null || id.isEmpty())
        {
            out.error("Particle", "an attached particle names the particle system");
            return;
        }
        if (!Particles.known(id))
        {
            out.error("Particle", "'" + id + "' is not a particle system");
            return;
        }

        EntityPart part = defaultPart;
        if (Bson.has(config, "Part"))
        {
            part = Bson.enumOf(EntityPart.class, config, "Part");
            if (part == null)
            {
                out.error("Part", "'" + Bson.str(config, "Part", "") + "' is not a model part; write"
                    + " \"Self\", \"PrimaryItem\" or \"SecondaryItem\"");
                return;
            }
        }

        String bone = Bson.str(config, "Bone", "");
        BsonDocument offset = Bson.doc(config, "Offset");

        out.emit(new AttachParticle(id, part, bone == null || bone.isEmpty() ? null : bone,
            Bson.has(config, "Scale") ? out.value(Bson.get(config, "Scale"), verb + ".Scale", 1.0f) : null,
            Particles.colour(config, out),
            Bson.has(offset, "X") ? out.value(Bson.get(offset, "X"), verb + ".Offset.X", 0.0f) : null,
            Bson.has(offset, "Y") ? out.value(Bson.get(offset, "Y"), verb + ".Offset.Y", 0.0f) : null,
            Bson.has(offset, "Z") ? out.value(Bson.get(offset, "Z"), verb + ".Offset.Z", 0.0f) : null,
            Bson.has(config, "Yaw") ? out.value(Bson.get(config, "Yaw"), verb + ".Yaw", 0.0f) : null,
            Bson.has(config, "Pitch") ? out.value(Bson.get(config, "Pitch"), verb + ".Pitch", 0.0f) : null,
            Bson.has(config, "Roll") ? out.value(Bson.get(config, "Roll"), verb + ".Roll", 0.0f) : null,
            Bson.bool(config, "Detached", false),
            Bson.bool(config, "ClearOnRemove", false),
            Audience.of(config, "Audience", out, Audience.All),
            Subject.of(config, "Target", out, Subject.Caster),
            Bson.has(config, "Range") ? out.value(Bson.get(config, "Range"), verb + ".Range", 0.0f) : null));
    }

    // ======================== EXECUTION ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> who = this.subject.resolve(ctx);
        if (who == null) return;

        // The packet addresses the model by network id.
        NetworkId networkId = ctx.getComponent(who, NetworkId.getComponentType());
        if (networkId == null) return;

        Vector3d where = Fx.positionOf(ctx, who);
        if (where == null && this.audience != Audience.Self) return;

        ModelParticle particle = new ModelParticle(this.particleId,
            this.scale != null ? this.scale.get(ctx) : 1.0f,
            this.colour, this.part, this.bone,
            offset(ctx), rotation(ctx),
            this.detached, this.clearOnRemove);

        Fx.send(ctx, who, this.audience, where, this.range != null ? this.range.get(ctx) : 0.0,
            new SpawnModelParticles(networkId.getId(), new ModelParticle[] {particle}));
    }

    @Nullable
    private Vector3f offset(AbilityContext ctx)
    {
        float x = this.offsetX != null ? this.offsetX.get(ctx) : 0.0f;
        float y = this.offsetY != null ? this.offsetY.get(ctx) : 0.0f;
        float z = this.offsetZ != null ? this.offsetZ.get(ctx) : 0.0f;
        return x == 0.0f && y == 0.0f && z == 0.0f ? null : new Vector3f(x, y, z);
    }

    /**
     * Sent in degrees, unlike {@link SpawnParticle}: the engine copies model-particle rotation
     * straight from asset to packet, while world particles go through a radians converter.
     */
    @Nullable
    private Direction rotation(AbilityContext ctx)
    {
        float y = this.yaw != null ? this.yaw.get(ctx) : 0.0f;
        float p = this.pitch != null ? this.pitch.get(ctx) : 0.0f;
        float r = this.roll != null ? this.roll.get(ctx) : 0.0f;
        return y == 0.0f && p == 0.0f && r == 0.0f ? null : new Direction(y, p, r);
    }
}
