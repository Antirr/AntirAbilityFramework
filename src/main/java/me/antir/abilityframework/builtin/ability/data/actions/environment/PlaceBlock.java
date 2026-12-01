package me.antir.abilityframework.builtin.ability.data.actions.environment;

import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.universe.world.SetBlockSettings;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.world.BlockClaims;
import me.antir.abilityframework.builtin.ability.data.world.Blocks;
import me.antir.abilityframework.builtin.ability.data.world.Fluids;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Writes a block at the position the loop is currently on.
 *
 * <pre>
 * { "PlaceBlock": { "Block": "Ice" } }
 * { "PlaceBlock": { "Block": "Stone", "Replace": true } }
 * </pre>
 *
 * <ul>
 * <li>The query decides where, as with {@code BreakBlock}.</li>
 * <li>{@code "Block"}: resolved at compile; unknown ids are load errors.</li>
 * <li>{@code "Replace"} (default false): without it only air or clutter (grass, torches) is
 *     filled. Protected and claimed blocks are never overwritten either way.</li>
 * <li>{@code "Fluids"}: {@code Clear} (default) drains the cell, since fluid is a separate palette
 *     and a wall through a lake would be waterlogged; {@code Keep} leaves it.</li>
 * </ul>
 */
public final class PlaceBlock implements IAction
{
    private final int blockId;
    @Nullable
    private final BlockType blockType;
    private final boolean replace;

    private final boolean drain;

    public PlaceBlock(int blockId, @Nullable BlockType blockType, boolean replace, boolean drain)
    {
        this.blockId = blockId;
        this.blockType = blockType;
        this.replace = replace;
        this.drain = drain;
    }

    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String name = Bson.str(config, "Block", "");
        if (name == null || name.isEmpty())
        {
            out.error("Block", "a placement names the block it writes");
            return;
        }

        int id = Blocks.id(name);
        if (id == Integer.MIN_VALUE)
        {
            out.error("Block", "'" + name + "' is not a block type");
            return;
        }
        boolean drain = BreakBlock.policy(config, "Fluids", "Clear", "Keep", out, "Clear (the default) to"
            + " drain the cell as the block goes in, or Keep to leave the water in it");

        out.emit(new PlaceBlock(id, Blocks.type(name), Bson.bool(config, "Replace", false), drain));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing || !ctx.hasBlock()) return;

        // An unloaded chunk counts as not vacant.
        if (!this.replace && !Blocks.vacant(ctx.world(), ctx.blockX(), ctx.blockY(), ctx.blockZ())) return;

        // Protected (Blocks.protectList) and claimed (BlockClaims) positions refuse even Replace.
        if (Blocks.indestructible(Blocks.idAt(ctx.world(), ctx.blockX(), ctx.blockY(), ctx.blockZ()))) return;

        if (BlockClaims.claimed(ctx.world(), ctx.blockX(), ctx.blockY(), ctx.blockZ())) return;

        if (Blocks.set(ctx.world(), ctx.blockX(), ctx.blockY(), ctx.blockZ(),
            this.blockId, this.blockType, SetBlockSettings.NONE))
        {
            ctx.worked = true;

            // No reflow: the cell is now filled.
            if (this.drain) Fluids.clear(ctx.world(), ctx.blockX(), ctx.blockY(), ctx.blockZ(), false);
        }
    }
}
