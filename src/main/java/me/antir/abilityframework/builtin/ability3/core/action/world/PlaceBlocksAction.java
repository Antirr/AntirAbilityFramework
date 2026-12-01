package me.antir.abilityframework.builtin.ability3.core.action.world;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.SetBlockSettings;
import com.hypixel.hytale.server.core.universe.world.World;
import me.antir.abilityframework.builtin.ability3.core.shape.Shape;
import me.antir.abilityframework.builtin.ability3.core.shape.ShapeBlocks;
import me.antir.abilityframework.builtin.ability3.core.shape.ShapeValue;
import me.antir.abilityframework.builtin.ability3.core.shape.SphereShape;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.world.BlockBatch;
import me.antir.abilityframework.builtin.ability3.world.BlockGuard;
import me.antir.abilityframework.builtin.ability3.world.BlockOps;
import org.joml.Vector3d;

/**
 * Fills a shape around ctx.self with a block type (DestroyBlocks' constructive twin):
 * center-out iteration, MaxBlocksPerPulse capping with the same multi-tick spread, only
 * air filled unless ReplaceSolid. Runtime placement — nothing is recorded or restored;
 * for a spawn-time structure that heals itself on despawn use the construct's
 * BlockStructure instead.
 *
 * <pre>{ "Type": "PlaceBlocks", "Shape": { "Type": "Sphere", "Radius": 2.0 },
 *   "Block": "Rock_Stone_Aqua", "MaxBlocksPerPulse": 96 }</pre>
 */
public class PlaceBlocksAction implements Action
{
    public static final BuilderCodec<PlaceBlocksAction> CODEC = BuilderCodec.builder(PlaceBlocksAction.class, PlaceBlocksAction::new)
        .append(new KeyedCodec<>("Shape", ShapeValue.CODEC, true), (a, v) -> a.shape = v, a -> a.shape).add()
        .append(new KeyedCodec<>("Block", Codec.STRING, true), (a, v) -> a.block = v, a -> a.block)
        .documentation("Block type id to place.").add()
        .append(new KeyedCodec<>("MaxBlocksPerPulse", ScaledFloat.CODEC), (a, v) -> a.maxBlocksPerPulse = v, a -> a.maxBlocksPerPulse)
        .documentation("0 = everything in one pulse; otherwise the remainder spreads across following ticks.").add()
        .append(new KeyedCodec<>("ReplaceSolid", Codec.BOOLEAN), (a, v) -> a.replaceSolid = v, a -> a.replaceSolid)
        .documentation("Also overwrite non-air blocks (default false: only air is filled).").add()
        .append(new KeyedCodec<>("YOffset", ScaledFloat.CODEC), (a, v) -> a.yOffset = v, a -> a.yOffset).add()
        .append(new KeyedCodec<>("RandomOffset", ScaledFloat.CODEC), (a, v) -> a.randomOffset = v, a -> a.randomOffset)
        .documentation("Displace the shape to a uniform random point within this horizontal radius of ctx.self; 0 = centered.").add()
        .append(new KeyedCodec<>("SendParticles", Codec.BOOLEAN), (a, v) -> a.sendParticles = v, a -> a.sendParticles)
        .documentation("Per-block build particle (a per-block client packet). Default true; set false for heavy placement.").add()
        .append(new KeyedCodec<>("DeferLighting", Codec.BOOLEAN), (a, v) -> a.deferLighting = v, a -> a.deferLighting)
        .documentation("Skip per-block relight and invalidate each touched chunk once instead. Default false; set true alongside SendParticles:false for heavy placement.").add()
        .build();

    private ShapeValue shape = ShapeValue.of(new SphereShape(2.0f));
    private String block = "";
    private ScaledFloat maxBlocksPerPulse = ScaledFloat.of(0);
    private boolean replaceSolid;
    private ScaledFloat yOffset = ScaledFloat.of(0.0f);
    private ScaledFloat randomOffset = ScaledFloat.of(0.0f);
    private boolean sendParticles = true;
    private boolean deferLighting;

    @Override
    public void link(LinkContext ctx)
    {
        shape.resolve(ctx, "Shape", true);
        maxBlocksPerPulse.resolve(ctx, "MaxBlocksPerPulse");
        yOffset.resolve(ctx, "YOffset");
        randomOffset.resolve(ctx, "RandomOffset");
        if (block.isEmpty()) ctx.error("PlaceBlocks needs a Block id");
        // The block type itself resolves lazily at execution (load order), like BlockStructure.
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        Shape resolved = shape.get(ctx);
        if (resolved == null) return;

        int typeIndex = BlockType.getAssetMap().getIndex(block);
        BlockType type = typeIndex >= 0 ? BlockType.getAssetMap().getAsset(typeIndex) : null;
        if (type == null) return;

        Vector3d position;
        if (ctx.originOverride != null) position = ctx.originOverride;
        else
        {
            TransformComponent transform = ctx.commandBuffer.getComponent(ctx.self, TransformComponent.getComponentType());
            if (transform == null) return;
            position = transform.getPosition();
        }
        int baseX = (int) Math.floor(position.x);
        int baseY = (int) Math.floor(position.y + yOffset.value(ctx));
        int baseZ = (int) Math.floor(position.z);
        float randomOffsetV = randomOffset.value(ctx);
        if (randomOffsetV > 0.0f)
        {
            double angle = ctx.rng.nextFloat() * Math.PI * 2.0;
            double distance = Math.sqrt(ctx.rng.nextFloat()) * randomOffsetV;
            baseX += (int) Math.round(Math.cos(angle) * distance);
            baseZ += (int) Math.round(Math.sin(angle) * distance);
        }

        int settings = sendParticles ? SetBlockSettings.NONE : SetBlockSettings.NO_SEND_PARTICLES;
        // One guard for the whole (possibly multi-tick) fill: the world config and the policy
        // list are snapshotted here rather than re-read per block.
        BlockGuard guard = BlockGuard.of(ctx.world, ctx.caster, ctx.self);
        Pulse pulse = new Pulse(ctx.world, resolved.blocks(), baseX, baseY, baseZ, (int) Math.round(maxBlocksPerPulse.value(ctx)),
            typeIndex, type, replaceSolid, settings, deferLighting, guard);
        if (pulse.run()) PulseContinuation.schedule(ctx, pulse::run);
    }

    /** One resumable shaped fill; run() returns true while blocks remain. */
    private static final class Pulse
    {
        private final BlockBatch batch;
        private final ShapeBlocks blocks;
        private final int baseX;
        private final int baseY;
        private final int baseZ;
        private final int perPulse;
        private final int typeIndex;
        private final BlockType type;
        private final boolean replaceSolid;
        private int index;

        Pulse(World world, ShapeBlocks blocks, int baseX, int baseY, int baseZ, int perPulse,
              int typeIndex, BlockType type, boolean replaceSolid, int settings, boolean deferLighting,
              BlockGuard guard)
        {
            this.batch = new BlockBatch(world, settings, deferLighting).guardedBy(guard);
            this.blocks = blocks;
            this.baseX = baseX;
            this.baseY = baseY;
            this.baseZ = baseZ;
            this.perPulse = perPulse;
            this.typeIndex = typeIndex;
            this.type = type;
            this.replaceSolid = replaceSolid;
            this.index = blocks.start();
        }

        boolean run()
        {
            int airId = BlockOps.airBlockId();
            int placed = 0;
            boolean more = false;
            int[] packed = blocks.packed();
            while (index < blocks.end())
            {
                if (perPulse > 0 && placed >= perPulse) { more = true; break; }

                int offset = packed[index++];
                int x = baseX + ShapeBlocks.unpackX(offset);
                int y = baseY + ShapeBlocks.unpackY(offset);
                int z = baseZ + ShapeBlocks.unpackZ(offset);
                int blockId = batch.blockId(x, y, z);
                if (blockId == Integer.MIN_VALUE || blockId == typeIndex) continue;
                if (!replaceSolid && blockId != airId) continue;

                batch.set(x, y, z, typeIndex, type, 0);
                placed++;
            }
            // One batched write per pulse (skips per-block particles + relight per the flags).
            batch.flush();
            return more;
        }
    }
}
