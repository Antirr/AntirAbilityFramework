package me.antir.abilityframework.builtin.ability.data.actions.effect;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.teleport.Teleport;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.constructEntity.Facing;
import me.antir.abilityframework.builtin.ability.data.constructEntity.Placement;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;
import org.bson.BsonValue;
import org.joml.Vector3d;

import javax.annotation.Nullable;

/**
 * The {@code "Teleport"} verb (named {@code Warp} to leave the engine's {@code Teleport} its name):
 * an instant move and/or turn.
 *
 * <pre>
 * { "Teleport": { "At": { "Look": { "Range": 12, "Pierce": 2, "Clearance": 2 } } } }
 * { "Teleport": { "At": "Hit", "Facing": { "From": "Target" } } }
 * { "Teleport": { "At": "Caster", "Target": "Target" } }
 * { "Teleport": { "At": { "From": "Target", "Offset": { "Forward": -1.5, "Flat": true } },
 *                 "Facing": { "From": "Target" } } }
 * { "Teleport": { "Facing": { "From": "Target" } } }
 * </pre>
 *
 * <ul>
 * <li>{@code "At"} is a {@link Placement} and {@code "Facing"} a {@link Facing}, the same blocks
 *     {@code Spawn} takes. No {@code At} turns in place; no {@code Facing} keeps the rotation. At
 *     least one is required.</li>
 * <li>{@code Facing} is measured in the caster's frame even when moving someone else.</li>
 * <li>Goes through the engine {@code Teleport} component (writing the transform rubber-bands the
 *     client), with a put so two casts in one tick resolve to the last.</li>
 * <li>Arrival resets momentum unless {@code "KeepMomentum": true}.</li>
 * </ul>
 */
public final class Warp implements IAction
{
    @Nullable
    private final Placement at;

    @Nullable
    private final Facing facing;

    private final boolean keepMomentum;
    private final Subject subject;

    public Warp(@Nullable Placement at, @Nullable Facing facing, boolean keepMomentum, Subject subject)
    {
        this.at = at;
        this.facing = facing;
        this.keepMomentum = keepMomentum;
        this.subject = subject;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);

        // Presence, not the compiled value: both blocks have a non-trivial default that "absent" must
        // not trigger.
        boolean hasAt = Bson.has(config, "At");
        boolean hasFacing = Bson.has(config, "Facing");
        if (!hasAt && !hasFacing)
        {
            out.error("At", "a teleport needs an At to move to, a Facing to turn to, or both");
            return;
        }

        out.emit(new Warp(
            hasAt ? Placement.compile(Bson.get(config, "At"), out) : null,
            hasFacing ? Facing.compile(Bson.get(config, "Facing"), out) : null,
            Bson.bool(config, "KeepMomentum", false),
            Subject.of(config, "Target", out, Subject.Caster)));
    }

    // ======================== RUNTIME ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        if (target == null) return;

        TransformComponent transform = ctx.getComponent(target, TransformComponent.getComponentType());
        if (transform == null) return;

        Vector3d arrival = this.at != null ? this.at.resolve(ctx) : null;
        // An unresolvable placement is a no-op, not a teleport to the origin.
        if (this.at != null && arrival == null) return;
        if (arrival == null) arrival = new Vector3d(transform.getPosition());

        // Start from the current rotations so whatever Facing does not touch survives.
        Rotation3f body = new Rotation3f(transform.getRotation());
        HeadRotation head = ctx.getComponent(target, HeadRotation.getComponentType());
        Rotation3f aim = new Rotation3f(head != null ? head.getRotation() : transform.getRotation());

        if (this.facing != null) Facing.apply(this.facing.pose(ctx, arrival), aim, body);

        Teleport teleport = new Teleport(arrival, body).setHeadRotation(aim);
        if (this.keepMomentum) teleport.withoutVelocityReset();

        ctx.getStore().putComponent(target, Teleport.getComponentType(), teleport);
        ctx.worked = true;
    }
}
