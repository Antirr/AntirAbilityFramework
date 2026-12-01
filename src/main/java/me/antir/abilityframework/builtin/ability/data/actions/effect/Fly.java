package me.antir.abilityframework.builtin.ability.data.actions.effect;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.components.FlightGrant;
import me.antir.abilityframework.components.PendingAttach;
import me.antir.abilityframework.systems.MovementSystems;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Grants client-side creative-style flight for a while, or revokes it.
 *
 * <pre>
 * { "Fly": { "For": 10 } }
 * { "Fly": { "For": 20, "Horizontal": 6, "Vertical": 4 } }
 * { "Fly": { "For": "8 + Level", "Target": "Target" } }
 * { "Fly": "End" }
 * </pre>
 *
 * <ul>
 * <li>Raises {@code FlyMode} and turns the flying state on (a separate movement-state packet), which
 *     is why {@code Movement} cannot do this.</li>
 * <li>Players only; an NPC is silently skipped.</li>
 * <li>{@code MovementSettings} is rebuilt on entity add, gamemode change and any model swap, so the
 *     grant is a {@link FlightGrant} lease that {@code MovementSystems.Flight} re-asserts each
 *     tick. A second grant refreshes the lease in place.</li>
 * <li>{@code "End"} revokes, restoring the mode from the holder's {@code defaultSettings}.</li>
 * <li>A flying client banks velocities it is sent and applies the total when flight ends: put a
 *     launch before the grant.</li>
 * <li>{@code "Horizontal"}/{@code "Vertical"}: blocks per second (creative is roughly 3 and 2),
 *     published as a {@code MovementOverrides} row under {@code MovementSystems.Flight.SOURCE}.</li>
 * </ul>
 */
public final class Fly implements IAction
{
    /** Blocks per second when unauthored, roughly creative's. */
    private static final float CREATIVE_HORIZONTAL = 3.0f;
    private static final float CREATIVE_VERTICAL = 2.0f;

    /** Null when this instruction revokes. */
    @Nullable
    private final Value seconds;

    @Nullable
    private final Value horizontal;
    @Nullable
    private final Value vertical;

    private final Subject subject;

    public Fly(@Nullable Value seconds, @Nullable Value horizontal, @Nullable Value vertical, Subject subject)
    {
        this.seconds = seconds;
        this.horizontal = horizontal;
        this.vertical = vertical;
        this.subject = subject;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        if (Bson.isScalar(body) && "End".equalsIgnoreCase(Bson.asString(body)))
        {
            out.emit(new Fly(null, null, null, Subject.Caster));
            return;
        }

        BsonDocument config = Bson.asDoc(body);
        if ("End".equalsIgnoreCase(Bson.str(config, "Mode", "")))
        {
            out.emit(new Fly(null, null, null, Subject.of(config, "Target", out, Subject.Caster)));
            return;
        }

        if (!Bson.has(config, "For"))
        {
            out.error("For", "a flight grant needs a For in seconds; write \"Fly\": \"End\" to revoke"
                + " one. A grant with no deadline never lets go, and its holder cannot land.");
            return;
        }

        out.emit(new Fly(
            out.value(Bson.get(config, "For"), "Fly.For", 0.0f),
            Bson.has(config, "Horizontal")
                ? out.value(Bson.get(config, "Horizontal"), "Fly.Horizontal", CREATIVE_HORIZONTAL) : null,
            Bson.has(config, "Vertical")
                ? out.value(Bson.get(config, "Vertical"), "Fly.Vertical", CREATIVE_VERTICAL) : null,
            Subject.of(config, "Target", out, Subject.Caster)));
    }

    // ======================== RUNTIME ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        if (target == null) return;

        if (ctx.getComponent(target, Player.getComponentType()) == null) return;

        if (this.seconds == null)
        {
            MovementSystems.Flight.revoke(ctx.getStore(), target);
            ctx.getStore().tryRemoveComponent(target, FlightGrant.getComponentType());
            ctx.worked = true;
            return;
        }

        float duration = this.seconds.get(ctx);
        if (duration <= 0.0f) return;

        // PendingAttach: a component queued earlier this tick is invisible to getComponent, and a
        // double attach would kill the flush.
        FlightGrant lease = PendingAttach.attach(ctx.getStore(), target,
            FlightGrant.getComponentType(), FlightGrant::new, ctx.tick());
        if (lease == null) return;

        lease.horizontalSpeed = this.horizontal == null ? CREATIVE_HORIZONTAL : Math.max(0.0f, this.horizontal.get(ctx));
        lease.verticalSpeed = this.vertical == null ? CREATIVE_VERTICAL : Math.max(0.0f, this.vertical.get(ctx));
        lease.expiresTick = ctx.tick() + Math.max(1, ctx.ticks(duration));

        // Granted now so flight starts this tick; the system only keeps it true.
        MovementSystems.Flight.grant(ctx.getStore(), target, lease);
        ctx.worked = true;
    }
}
