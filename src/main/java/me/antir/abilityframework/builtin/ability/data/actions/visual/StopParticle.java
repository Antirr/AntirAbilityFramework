package me.antir.abilityframework.builtin.ability.data.actions.visual;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.Position;
import com.hypixel.hytale.protocol.packets.world.CancelParticleSystems;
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
import java.util.List;

/**
 * Stops particle systems that are already playing, inside a box.
 *
 * <pre>
 * { "StopParticle": "Vfx_Domain_Aura" }
 * { "StopParticle": { "Particle": ["Vfx_Aura", "Vfx_Motes"], "Radius": 12, "Instant": true } }
 * { "StopParticle": { "At": { "Look": { "Range": 20 } }, "Radius": 6 } }
 * </pre>
 *
 * <ul>
 * <li>Looping systems need this, usually in a channel's {@code Finally}.</li>
 * <li>The engine cancels by region, not handle: every client clears matching systems inside the
 *     box. Keep {@code "Radius"} (default {@link #DEFAULT_RADIUS}) as small as certainly contains
 *     the effect, or a nearby caster's identical aura goes too. No {@code "Particle"} clears every
 *     system in the box.</li>
 * <li>{@code "Instant"} (default false): emitted particles vanish instead of finishing.</li>
 * <li>Sent to the box radius plus particle view distance, so onlookers outside it stop too.</li>
 * </ul>
 */
public final class StopParticle implements IAction
{
    private static final float DEFAULT_RADIUS = 8.0f;

    @Nullable
    private final String[] particleIds;
    private final Placement at;
    @Nullable
    private final Value radius;
    private final boolean instant;
    private final Audience audience;
    private final Subject subject;

    public StopParticle(@Nullable String[] particleIds, Placement at, @Nullable Value radius,
                        boolean instant, Audience audience, Subject subject)
    {
        this.particleIds = particleIds;
        this.at = at;
        this.radius = radius;
        this.instant = instant;
        this.audience = audience;
        this.subject = subject;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);

        List<String> named = Bson.isScalar(body)
            ? (Bson.asString(body) == null ? List.of() : List.of(Bson.asString(body)))
            : Bson.strings(config, "Particle");

        for (String id : named)
        {
            if (!Particles.known(id))
            {
                out.error("Particle", "'" + id + "' is not a particle system");
                return;
            }
        }

        Subject subject = Subject.of(config, "Target", out, Subject.Caster);
        Placement at = SpawnParticle.at(config, subject, out);

        out.emit(new StopParticle(named.isEmpty() ? null : named.toArray(new String[0]), at,
            Bson.has(config, "Radius") ? out.value(Bson.get(config, "Radius"), "StopParticle.Radius", DEFAULT_RADIUS) : null,
            Bson.bool(config, "Instant", false),
            Audience.of(config, "Audience", out, Audience.All),
            subject));
    }

    // ======================== EXECUTION ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Vector3d centre = this.at.resolve(ctx);
        if (centre == null) return;

        double reach = this.radius != null ? Math.max(0.0, this.radius.get(ctx)) : DEFAULT_RADIUS;
        Ref<EntityStore> who = this.subject.resolve(ctx);
        if (who == null && this.audience == Audience.Self) return;

        CancelParticleSystems packet = new CancelParticleSystems(
            new Position(centre.x - reach, centre.y - reach, centre.z - reach),
            new Position(centre.x + reach, centre.y + reach, centre.z + reach),
            this.particleIds, this.instant);

        Fx.send(ctx, who, this.audience, centre, reach + Fx.DEFAULT_RANGE, packet);
    }
}
