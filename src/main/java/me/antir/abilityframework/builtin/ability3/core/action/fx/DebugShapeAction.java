package me.antir.abilityframework.builtin.ability3.core.action.fx;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.Anchor;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.debug.DebugUtils;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * Draws an engine debug shape at the anchor — the {@link DebugUtils} cube/sphere primitives
 * lifted into the action DSL, so content can mark authored points (Projection Trace frames,
 * placement telegraphs) with crisp shapes instead of particle systems. Unconditional: unlike
 * the query envelopes this does NOT require /aaf debug — the author asked for the shape.
 *
 * <pre>{ "Type": "DebugShape", "Shape": "Cube", "Size": 0.4, "Color": "#00ffff", "Seconds": 2.0 }</pre>
 */
public class DebugShapeAction implements Action
{
    public static final BuilderCodec<DebugShapeAction> CODEC = BuilderCodec.builder(DebugShapeAction.class, DebugShapeAction::new)
        .<String>append(new KeyedCodec<>("Shape", Codec.STRING), (a, v) -> a.shape = v != null ? v : "Cube", a -> a.shape)
        .documentation("\"Cube\" (default) or \"Sphere\".").add()
        .append(new KeyedCodec<>("Size", ScaledFloat.CODEC), (a, v) -> a.size = v, a -> a.size)
        .documentation("Full width in blocks — cube edge length / sphere diameter, same real size either way (default 0.4). Scales per level.").add()
        .append(new KeyedCodec<>("Seconds", ScaledFloat.CODEC), (a, v) -> a.seconds = v, a -> a.seconds)
        .documentation("How long the shape lingers (default 1.5).").add()
        .<String>append(new KeyedCodec<>("Color", Codec.STRING), (a, v) -> a.color = v, a -> a.color)
        .documentation("Hex #RRGGBB (default cyan).").add()
        .append(new KeyedCodec<>("YOffset", ScaledFloat.CODEC), (a, v) -> a.yOffset = v, a -> a.yOffset)
        .documentation("Raise the shape this many blocks above the anchor (default 0).").add()
        .append(new KeyedCodec<>("Target", Anchor.CODEC), (a, v) -> a.target = v != null ? v : Anchor.Self, a -> a.target)
        .documentation("Where to draw: Self (default), Caster, or Targets (each gathered target).").add()
        .build();

    private String shape = "Cube";
    private ScaledFloat size = ScaledFloat.of(0.4f);
    private ScaledFloat seconds = ScaledFloat.of(1.5f);
    private String color;
    private ScaledFloat yOffset = ScaledFloat.of(0.0f);
    private Anchor target = Anchor.Self;

    @Override
    public void link(LinkContext ctx)
    {
        size.resolve(ctx, "Size");
        size.validateRange(ctx, "Size", 0.01f, 64.0f);
        seconds.resolve(ctx, "Seconds");
        seconds.validateRange(ctx, "Seconds", 0.05f, 600.0f);
        yOffset.resolve(ctx, "YOffset");
        if (!shape.equals("Cube") && !shape.equals("Sphere")) ctx.error("unknown Shape \"" + shape + "\" (Cube|Sphere)");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.world == null) return;
        switch (target)
        {
            case Caster -> draw(ctx, positionOf(ctx, ctx.caster));
            case Self -> draw(ctx, ctx.originOverride != null ? new Vector3d(ctx.originOverride) : positionOf(ctx, ctx.self));
            case Targets ->
            {
                for (int i = 0; i < ctx.targetCount; i++)
                {
                    Vector3d pos = ctx.hasHitLocation[i]
                        ? new Vector3d(ctx.hitLocations[i].x(), ctx.hitLocations[i].y(), ctx.hitLocations[i].z())
                        : positionOf(ctx, ctx.targets[i]);
                    draw(ctx, pos);
                }
            }
        }
    }

    private static Vector3d positionOf(AbilityContext ctx, Ref<EntityStore> ref)
    {
        if (ref == null || !ref.isValid()) return null;
        TransformComponent transform = ctx.commandBuffer.getComponent(ref, TransformComponent.getComponentType());
        return transform != null ? new Vector3d(transform.getPosition()) : null;
    }

    private void draw(AbilityContext ctx, Vector3d pos)
    {
        if (pos == null) return;
        Vector3f rgb = parseColor(color);
        Vector3d at = new Vector3d(pos.x, pos.y + ctx.scaled(yOffset), pos.z);
        float life = ctx.scaled(seconds);
        double dimension = ctx.scaled(size);
        if (shape.equals("Sphere")) DebugUtils.addSphere(ctx.world, at, rgb, 0.35f, dimension, life);
        else DebugUtils.addCube(ctx.world, at, rgb, dimension, life);
    }

    private static Vector3f parseColor(String hex)
    {
        if (hex == null || hex.isEmpty()) return DebugUtils.COLOR_CYAN;
        String s = hex.startsWith("#") ? hex.substring(1) : hex;
        try
        {
            int rgb = Integer.parseInt(s, 16);
            return new Vector3f(((rgb >> 16) & 0xFF) / 255.0f, ((rgb >> 8) & 0xFF) / 255.0f, (rgb & 0xFF) / 255.0f);
        }
        catch (NumberFormatException e)
        {
            return DebugUtils.COLOR_CYAN;
        }
    }
}
