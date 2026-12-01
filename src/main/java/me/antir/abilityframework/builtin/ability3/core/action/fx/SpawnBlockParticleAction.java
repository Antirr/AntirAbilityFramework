package me.antir.abilityframework.builtin.ability3.core.action.fx;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.Anchor;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.BlockParticleEvent;
import com.hypixel.hytale.protocol.Position;
import com.hypixel.hytale.protocol.packets.world.SpawnBlockParticleSystem;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.universe.world.ParticleUtil;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.core.vfx.Vfx;
import org.joml.Vector3d;

/**
 * Spawns a block-textured particle burst (break/walk-style debris) at the {@code Target}
 * anchor position (default: {@code Self}) — the third engine particle path next to
 * world-space systems ({@link SpawnParticleAction}) and model-attached systems
 * ({@link SpawnModelParticleAction}). Hit locations are preferred for {@code Targets},
 * so impact debris lands where the hit landed.
 *
 * <p>The block resolves lazily at fire time (block assets may load after abilities),
 * matching BlockStructure's behavior; an unknown id no-ops.
 *
 * <p>JSON: {@code {"Type": "SpawnBlockParticle", "Block": "Stone", "Event": "Break"}}
 */
public class SpawnBlockParticleAction implements Action
{
    public static final BuilderCodec<SpawnBlockParticleAction> CODEC = BuilderCodec.builder(SpawnBlockParticleAction.class, SpawnBlockParticleAction::new)
        .append(new KeyedCodec<>("Block", Codec.STRING, true), (a, v) -> a.blockId = v != null ? v : "", a -> a.blockId)
        .documentation("Block type id whose texture the debris uses.").add()
        .append(new KeyedCodec<>("Event", new EnumCodec<>(BlockParticleEvent.class)), (a, v) -> a.event = v != null ? v : BlockParticleEvent.Break, a -> a.event)
        .documentation("Engine block-particle event shape (Break, Walk, ...). Default Break.").add()
        .append(new KeyedCodec<>("YOffset", ScaledFloat.CODEC), (a, v) -> a.yOffset = v, a -> a.yOffset).add()
        .append(new KeyedCodec<>("Target", Anchor.CODEC), (a, v) -> a.target = v != null ? v : Anchor.Self, a -> a.target).add()
        .build();

    private String blockId = "";
    private BlockParticleEvent event = BlockParticleEvent.Break;
    private ScaledFloat yOffset = ScaledFloat.of(0.0f);
    private Anchor target = Anchor.Self;

    @Override
    public void link(LinkContext ctx)
    {
        if (blockId.isEmpty()) ctx.error("SpawnBlockParticle is missing its \"Block\"");
        yOffset.resolve(ctx, "YOffset");
        // The block type itself resolves lazily at fire time (load order), like BlockStructure.
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        switch (target) {
            case Caster -> spawnAt(ctx, positionOf(ctx, ctx.caster));
            case Self -> spawnAt(ctx, positionOf(ctx, ctx.self));
            case Targets ->
            {
                for (int i = 0; i < ctx.targetCount; i++)
                {
                    Vector3d pos = ctx.hasHitLocation[i] ? new Vector3d(ctx.hitLocations[i].x(), ctx.hitLocations[i].y(), ctx.hitLocations[i].z())
                        : positionOf(ctx, ctx.targets[i]);
                    spawnAt(ctx, pos);
                }
            }
        }
    }

    private static Vector3d positionOf(AbilityContext ctx, Ref<EntityStore> ref) {
        return Vfx.entityPosition(ctx.commandBuffer, ref);
    }

    private void spawnAt(AbilityContext ctx, Vector3d pos)
    {
        if (pos == null) return;

        int typeIndex = BlockType.getAssetMap().getIndex(blockId);
        if (typeIndex < 0) return;

        float yOffsetV = yOffset.value(ctx);
        if (yOffsetV != 0f) {
            pos.add(0d, yOffsetV, 0d);
        }
        SpawnBlockParticleSystem packet = new SpawnBlockParticleSystem(typeIndex, event, null, new Position(pos.x(), pos.y(), pos.z()));
        Vfx.broadcast(ctx.commandBuffer, pos, ParticleUtil.DEFAULT_PARTICLE_DISTANCE, null, packet);
    }
}
