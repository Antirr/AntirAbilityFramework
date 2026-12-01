package me.antir.abilityframework.builtin.ability3.core.action.motion;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.Anchor;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.component.Marker.WaterWalk;
import me.antir.abilityframework.builtin.ability3.systems.WaterWalkSystem;

import java.util.logging.Level;

/**
 * PROTOTYPE — grants {@link WaterWalk} to the anchor for {@code Duration} seconds, so it walks on the
 * surface of any fluid it steps onto (a moving platform of solid {@code SurfaceBlock} blocks laid under
 * the feet by {@link WaterWalkSystem}; real walk physics + animation, and the blocks are restored to air
 * as the entity moves off). Refreshing extends rather than shortens a running effect. Defaults to the caster.
 *
 * <pre>{ "Type": "WaterWalk", "Duration": 15 }                                    // default Aaf_Solid_Water surface
 * { "Type": "WaterWalk", "Duration": 15, "SurfaceBlock": "Rock_Ice" }        // visible ice platform instead</pre>
 */
public class WaterWalkAction implements Action
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    public static final BuilderCodec<WaterWalkAction> CODEC = BuilderCodec.builder(WaterWalkAction.class, WaterWalkAction::new)
        .append(new KeyedCodec<>("Duration", ScaledFloat.CODEC), (a, v) -> a.duration = v, a -> a.duration)
        .documentation("Seconds the water-walking lasts.").add()
        .append(new KeyedCodec<>("SurfaceBlock", Codec.STRING), (a, v) -> a.surfaceBlock = v != null ? v : "Aaf_Solid_Water", a -> a.surfaceBlock)
        .documentation("Block id laid under the feet as the walkable surface. Default Aaf_Solid_Water (a solid block textured like water, so the swap reads as unchanged fluid); any solid block id works.").add()
        .append(new KeyedCodec<>("Target", Anchor.CODEC), (a, v) -> a.target = v != null ? v : Anchor.Caster, a -> a.target)
        .documentation("Who gets it: Caster (default), Self, or Targets.").add()
        .build();

    private ScaledFloat duration = ScaledFloat.of(15.0f);
    private String surfaceBlock = "Aaf_Solid_Water";
    private Anchor target = Anchor.Caster;

    public WaterWalkAction() {}

    @Override
    public void link(LinkContext ctx)
    {
        duration.resolve(ctx, "Duration");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        int blockId = BlockType.getAssetMap().getIndex(surfaceBlock);
        if (blockId == Integer.MIN_VALUE)
        {
            LOGGER.at(Level.WARNING).log("[WaterWalk] unknown SurfaceBlock '%s' — effect not applied", surfaceBlock);
            return;
        }
        BlockType type = BlockType.getAssetMap().getAsset(blockId);
        if (type == null) return;

        switch (target)
        {
            case Caster -> apply(ctx, ctx.caster, blockId, type);
            case Self -> apply(ctx, ctx.self, blockId, type);
            case Targets ->
            {
                for (int i = 0; i < ctx.targetCount; i++) apply(ctx, ctx.targets[i], blockId, type);
            }
        }
    }

    private void apply(AbilityContext ctx, Ref<EntityStore> entity, int blockId, BlockType type)
    {
        if (entity == null || !entity.isValid()) return;
        WaterWalk ww = ctx.ensureComponent(entity, WaterWalk.getComponentType());
        ww.secondsRemaining = Math.max(ww.secondsRemaining, ctx.scaled(duration));
        ww.surfaceBlockId = blockId;
        ww.surfaceType = type;
    }
}
