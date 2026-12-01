package me.antir.abilityframework.builtin.ability.data.actions.visual;

import com.hypixel.hytale.protocol.Color;
import com.hypixel.hytale.protocol.Position;
import com.hypixel.hytale.protocol.packets.world.SpawnParticleSystem;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.fx.Audience;
import me.antir.abilityframework.builtin.ability.data.fx.Fx;
import me.antir.abilityframework.builtin.ability.data.fx.Particles;
import me.antir.abilityframework.builtin.ability.data.query.QueryKind;
import me.antir.abilityframework.builtin.ability.data.query.QueryResult;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;
import org.joml.Vector3d;

import javax.annotation.Nullable;

/**
 * Debug verb: draws the last query's results as particles (place it between the query and its
 * consumer).
 *
 * <pre>
 * { "ShowShape": {} }
 * { "ShowShape": { "Particle": "Magic_Hit", "Every": 4, "Scale": 0.2, "Colour": "#66CCFF" } }
 * { "ShowShape": { "Take": "Entities", "Particle": "Magic_Hit" } }
 * </pre>
 *
 * <ul>
 * <li>Draws what the sweep took (blocks at their centres, or one dot per entity), not the volume
 *     tested. {@link me.antir.abilityframework.builtin.ability.data.query.QueryDebug}
 *     ({@code /ability debug}, {@code /hitdetection}) draws the volume.</li>
 * <li>{@code "Take"}: {@code Blocks} (default) or {@code Entities}.</li>
 * <li>{@code "Every"} (default 4) samples results; {@code "Limit"} (default
 *     {@link #DEFAULT_LIMIT}) is a hard cap, since a mis-stamped shape could otherwise send
 *     thousands of packets.</li>
 * </ul>
 */
public final class ShowShape implements IAction
{
    private static final int DEFAULT_LIMIT = 96;

    private final String particleId;
    private final QueryKind take;
    private final int every;
    private final int limit;
    @Nullable
    private final Value scale;
    @Nullable
    private final Color colour;
    @Nullable
    private final Value seconds;
    @Nullable
    private final Value range;

    public ShowShape(String particleId, QueryKind take, int every, int limit, @Nullable Value scale,
                     @Nullable Color colour, @Nullable Value seconds, @Nullable Value range)
    {
        this.particleId = particleId;
        this.take = take;
        this.every = every;
        this.limit = limit;
        this.scale = scale;
        this.colour = colour;
        this.seconds = seconds;
        this.range = range;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String id = Bson.isScalar(body) ? Bson.asString(body) : Bson.str(config, "Particle", "Magic_Hit");
        if (id == null || id.isEmpty()) id = "Magic_Hit";
        if (!Particles.known(id))
        {
            out.error("Particle", "'" + id + "' is not a particle system");
            return;
        }

        String named = Bson.str(config, "Take", "Blocks");
        QueryKind take = switch (named == null ? "Blocks" : named)
        {
            case "Blocks", "Block" -> QueryKind.BLOCK;
            case "Entities", "Entity" -> QueryKind.ENTITY;
            default -> null;
        };
        if (take == null)
        {
            out.error("Take", "'" + named + "' is not something a query collects; write Blocks or Entities");
            return;
        }

        out.emit(new ShowShape(id, take,
            Math.max(1, Bson.i(config, "Every", 4)),
            Math.max(1, Bson.i(config, "Limit", DEFAULT_LIMIT)),
            Bson.has(config, "Scale") ? out.value(Bson.get(config, "Scale"), "ShowShape.Scale", 0.25f) : null,
            Particles.colour(config, out),
            Bson.has(config, "Seconds") ? out.value(Bson.get(config, "Seconds"), "ShowShape.Seconds", 0.0f) : null,
            Bson.has(config, "Range") ? out.value(Bson.get(config, "Range"), "ShowShape.Range", 0.0f) : null));
    }

    // ======================== RUNTIME ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        QueryResult result = ctx.cast().lastQuery;
        if (result == null) return;

        int total = result.size(this.take);
        if (total <= 0) return;

        float scale = this.scale != null ? this.scale.get(ctx) : 0.25f;
        float seconds = this.seconds != null ? Math.max(0.0f, this.seconds.get(ctx)) : 0.0f;
        double range = this.range != null ? this.range.get(ctx) : 0.0;

        int drawn = 0;
        for (int i = 0; i < total && drawn < this.limit; i += this.every)
        {
            Vector3d where = at(ctx, result, i);
            if (where == null) continue;

            drawn++;
            Fx.send(ctx, null, Audience.All, where, range, new SpawnParticleSystem(this.particleId, null,
                new Position(where.x, where.y, where.z), null, scale, this.colour, seconds));
        }
    }

    @Nullable
    private Vector3d at(AbilityContext ctx, QueryResult result, int index)
    {
        if (this.take == QueryKind.BLOCK)
        {
            return new Vector3d(result.blockX(index) + 0.5, result.blockY(index) + 0.5,
                result.blockZ(index) + 0.5);
        }
        return Fx.positionOf(ctx, result.entity(index));
    }
}
