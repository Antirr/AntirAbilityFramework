package me.antir.abilityframework.builtin.ability3.component.construct.behaviors;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.core.shape.DomeShellShape;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.core.shape.Shape;
import me.antir.abilityframework.builtin.ability3.core.shape.ShapeBlocks;
import me.antir.abilityframework.builtin.ability3.core.shape.ShapeValue;
import me.antir.abilityframework.builtin.ability3.world.BlockAction;
import me.antir.abilityframework.builtin.ability3.world.BlockGuard;
import me.antir.abilityframework.builtin.ability3.world.BlockOps;

import java.util.logging.Level;

/**
 * A physical structure (design doc 8.7): the baked shape placed as real blocks with a
 * record-and-restore buffer — prior block ids are captured at placement and written
 * back when the construct ends (BlockStructureSystem hooks entity removal). Doubles as
 * its own JSON definition (the "BlockStructure" block on SpawnConstruct).
 */
public class BlockStructure implements Component<EntityStore>
{
    private final HytaleLogger logger = HytaleLogger.forEnclosingClass();
    public static final BuilderCodec<BlockStructure> CODEC = BuilderCodec.builder(BlockStructure.class, BlockStructure::new)
        .append(new KeyedCodec<>("Shape", ShapeValue.CODEC, true), (b, v) -> b.shape = v, b -> b.shape).add()
        .append(new KeyedCodec<>("Block", Codec.STRING, true), (b, v) -> b.blockId = v, b -> b.blockId).add()
        .append(new KeyedCodec<>("RestoreOnEnd", Codec.BOOLEAN), (b, v) -> b.restoreOnEnd = v, b -> b.restoreOnEnd).add()
        .append(new KeyedCodec<>("ReplaceSolid", Codec.BOOLEAN), (b, v) -> b.replaceSolid = v, b -> b.replaceSolid)
        .documentation("Also overwrite non-air blocks (default false: only air is filled).").add()
        .build();

    private ShapeValue shape = ShapeValue.of(new DomeShellShape());
    private String blockId = "";
    private boolean restoreOnEnd = true;
    private boolean replaceSolid;

    // Per-spawned-copy record buffer: absolute packed-relative offsets + prior ids.
    private transient int baseX;
    private transient int baseY;
    private transient int baseZ;
    private transient int[] placedOffsets;
    private transient int[] priorIds;
    private transient int placedCount;

    public static ComponentType<EntityStore, BlockStructure> getComponentType() {
        return AbilitiesModule.blockStructureType();
    }

    public void link(LinkContext ctx)
    {
        shape.resolve(ctx, "Shape");
        if (blockId.isEmpty()) ctx.error("BlockStructure needs a Block id");
        // The block type itself resolves lazily at placement (load order).
    }

    /**
     * Places the structure and records prior block states. Called once at spawn.
     *
     * <p>Gated through {@code owner}'s {@link BlockGuard}: a conjured wall is the construct's
     * owner editing the world, so a claim that would refuse them refuses it. Positions the
     * guard denies are simply not placed AND not recorded, so {@link #restore} never writes
     * back a block it did not take.
     */
    public void place(World world, @javax.annotation.Nullable Ref<EntityStore> owner, double x, double y, double z)
    {
        Shape resolved = shape.get();
        if (resolved == null) return;

        int typeIndex = BlockType.getAssetMap().getIndex(blockId);
        BlockType type = typeIndex >= 0 ? BlockType.getAssetMap().getAsset(typeIndex) : null;
        if (type == null)
        {
            logger.at(Level.WARNING).log("unknown BlockStructure block '%s'", blockId);
            return;
        }
        baseX = (int) Math.floor(x);
        baseY = (int) Math.floor(y);
        baseZ = (int) Math.floor(z);

        BlockOps blockOps = new BlockOps(world).guardedBy(BlockGuard.of(world, owner));
        ShapeBlocks blocks = resolved.blocks();
        placedOffsets = new int[blocks.count()];
        priorIds = new int[blocks.count()];
        placedCount = 0;
        int airId = BlockOps.airBlockId();
        int[] packed = blocks.packed();
        for (int i = blocks.start(); i < blocks.end(); i++)
        {
            int offset = packed[i];
            int wx = baseX + ShapeBlocks.unpackX(offset);
            int wy = baseY + ShapeBlocks.unpackY(offset);
            int wz = baseZ + ShapeBlocks.unpackZ(offset);
            int prior = blockOps.blockId(wx, wy, wz);
            if (prior == Integer.MIN_VALUE || prior == typeIndex) continue;
            if (!replaceSolid && prior != airId) continue;
            // Ask BEFORE recording: a denied position must not enter the restore list, or
            // teardown would write our block type into ground we were never allowed to touch.
            if (!blockOps.guard().allows(wx, wy, wz, BlockAction.PLACE)) continue;
            placedOffsets[placedCount] = offset;
            priorIds[placedCount] = prior;
            placedCount++;
            blockOps.setBlock(wx, wy, wz, typeIndex, type, 0);
        }
    }

    /** Writes the recorded prior blocks back (construct ended). */
    public void restore(World world)
    {
        if (!restoreOnEnd || placedOffsets == null) return;

        BlockOps blockOps = new BlockOps(world);
        for (int i = 0; i < placedCount; i++)
        {
            int offset = placedOffsets[i];
            int wx = baseX + ShapeBlocks.unpackX(offset);
            int wy = baseY + ShapeBlocks.unpackY(offset);
            int wz = baseZ + ShapeBlocks.unpackZ(offset);
            BlockType prior = BlockType.getAssetMap().getAsset(priorIds[i]);
            if (prior != null) blockOps.setBlock(wx, wy, wz, priorIds[i], prior, 0);
        }
        placedCount = 0;
    }

    @Override
    public Component<EntityStore> clone()
    {
        BlockStructure copy = new BlockStructure();
        copy.shape = shape;
        copy.blockId = blockId;
        copy.restoreOnEnd = restoreOnEnd;
        copy.replaceSolid = replaceSolid;
        return copy;
    }
}
