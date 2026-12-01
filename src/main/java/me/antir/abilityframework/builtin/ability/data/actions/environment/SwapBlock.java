package me.antir.abilityframework.builtin.ability.data.actions.environment;

import com.hypixel.hytale.server.core.universe.world.SetBlockSettings;
import com.hypixel.hytale.server.core.universe.world.World;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.world.BlockClaims;
import me.antir.abilityframework.builtin.ability.data.world.Blocks;
import me.antir.abilityframework.builtin.ability.data.world.Fluids;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.constructEntity.Placement;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;
import org.bson.BsonValue;
import org.joml.Vector3d;

import javax.annotation.Nullable;

/**
 * Exchanges the blocks at two cells. Moves no entity ({@code Teleport} does that half).
 *
 * <pre>
 * { "ForEach": { "Take": "Blocks", "Do": [ { "SwapBlock": { "At": "Block", "With": "Caster" } } ] } }
 * { "SwapBlock": { "At": "Caster", "With": "Target" } }
 * </pre>
 *
 * <ul>
 * <li>{@code "At"}/{@code "With"}: {@link Placement}s. Air is exchangeable.</li>
 * <li>One call rather than two moves: both writes are deferred, so a second move's clear would eat
 *     the first move's fill.</li>
 * <li>{@code "Only"}: a {@code BlockTypeList} asset restricting what travels (e.g. the engine's
 *     {@code AllScatter}); omitted, anything moves. A named list, because a derived "scenery" rule
 *     excluded rubble and stick piles (they carry a pickup interaction).</li>
 * <li>Block entities, protected blocks and claimed cells never move. If either end refuses, neither
 *     is written and no work is reported.</li>
 * <li>{@code "Quiet"} (default true): no drops, audio or particles. Notify and state updates stay on.</li>
 * </ul>
 */
public final class SwapBlock implements IAction
{
    private static final int QUIET = SetBlockSettings.NO_DROP_ITEMS
        | SetBlockSettings.NO_SEND_PARTICLES
        | SetBlockSettings.NO_SEND_AUDIO;

    private final Placement at;
    private final Placement with;

    /** Null to move whatever is there. */
    @Nullable
    private final String only;

    private final int settings;

    public SwapBlock(Placement at, Placement with, @Nullable String only, int settings)
    {
        this.at = at;
        this.with = with;
        this.only = only;
        this.settings = settings;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        if (!Bson.has(config, "At") || !Bson.has(config, "With"))
        {
            out.error("At", "an exchange needs both of its ends — write At and With, each a placement"
                + " like \"Block\", \"Caster\" or \"Target\"");
            return;
        }

        out.emit(new SwapBlock(
            Placement.compile(Bson.get(config, "At"), out),
            Placement.compile(Bson.get(config, "With"), out),
            Bson.str(config, "Only", null),
            Bson.bool(config, "Quiet", true) ? QUIET : SetBlockSettings.NO_DROP_ITEMS));
    }

    // ======================== RUNTIME ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        World world = ctx.world();
        if (world == null) return;

        Vector3d here = this.at.resolve(ctx);
        Vector3d there = this.with.resolve(ctx);
        if (here == null || there == null) return;

        int hereX = (int) Math.floor(here.x);
        int hereY = (int) Math.floor(here.y);
        int hereZ = (int) Math.floor(here.z);
        int thereX = (int) Math.floor(there.x);
        int thereY = (int) Math.floor(there.y);
        int thereZ = (int) Math.floor(there.z);

        if (hereX == thereX && hereY == thereY && hereZ == thereZ) return;

        // Both reads happen before either write is queued.
        long from = state(world, hereX, hereY, hereZ);
        long to = state(world, thereX, thereY, thereZ);
        if (from == Blocks.NOT_LOADED || to == Blocks.NOT_LOADED) return;
        if (from == to) return;

        // Both ends checked before either is written, so a refusal cannot duplicate or delete a block.
        if (!movable(world, from, hereX, hereY, hereZ)) return;
        if (!movable(world, to, thereX, thereY, thereZ)) return;

        write(world, thereX, thereY, thereZ, from);
        write(world, hereX, hereY, hereZ, to);
        ctx.worked = true;
    }

    /** {@link Blocks#NOT_LOADED} when out of the world or unloaded. */
    private static long state(World world, int x, int y, int z)
    {
        return Blocks.stateAt(world, x, y, z);
    }

    /**
     * Air always moves. Block entities never do: their contents live in the chunk store, so the
     * block would arrive empty.
     */
    private boolean movable(World world, long state, int x, int y, int z)
    {
        int id = Blocks.stateId(state);
        if (id == Blocks.air()) return true;
        // Protected (Blocks.protectList) and claimed (BlockClaims) cells refuse before Only is asked.
        if (Blocks.indestructible(id)) return false;
        if (BlockClaims.claimed(world, x, y, z)) return false;
        if (!Blocks.inList(this.only, id)) return false;
        return !Blocks.hasBlockEntity(world, x, y, z);
    }

    /**
     * Through {@code restoreAll} so rotation and filler survive. Drains the cell, since fluid is a
     * separate palette.
     */
    private void write(World world, int x, int y, int z, long state)
    {
        Blocks.restoreAll(world, new long[] { Blocks.pack(x, y, z) },
            new long[] { state }, null, 1, this.settings);
        if (Blocks.stateId(state) != Blocks.air()) Fluids.clear(world, x, y, z, false);
    }
}
