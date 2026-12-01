package me.antir.abilityframework.builtin.ability3.core.shape;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.debug.AbilityDebug;

/**
 * A hollow shell: {"Type": "SphereShell", "Radius": 6.0, "Thickness": 1.0}. Block view
 * = radial-family range (inner→outer).
 */
public class SphereShellShape implements Shape
{
    public static final BuilderCodec<SphereShellShape> CODEC = BuilderCodec.builder(SphereShellShape.class, SphereShellShape::new)
        .append(new KeyedCodec<>("Radius", ScaledFloat.CODEC), (s, v) -> s.radiusSpec = v, s -> s.radiusSpec).add()
        .append(new KeyedCodec<>("Thickness", ScaledFloat.CODEC), (s, v) -> s.thicknessSpec = v, s -> s.thicknessSpec).add()
        .build();

    private ScaledFloat radiusSpec = ScaledFloat.of(4.0f);
    private ScaledFloat thicknessSpec = ScaledFloat.of(1.0f);
    protected float radius = 4.0f;
    protected float thickness = 1.0f;
    private transient ShapeBlocks blocks;

    @Override
    public void link(LinkContext ctx)
    {
        radiusSpec.resolve(ctx, "Radius");
        radius = radiusSpec.get(1);
        thicknessSpec.resolve(ctx, "Thickness");
        thickness = thicknessSpec.get(1);
        if (radius <= 0.0f || radius > Shapes.MAX_BLOCK_RADIUS) ctx.error("Radius must be in (0, " + Shapes.MAX_BLOCK_RADIUS + "]");
        if (thickness <= 0.0f || thickness > radius) ctx.error("Thickness must be in (0, Radius]");
    }

    @Override
    public String key() {
        return "sphereshell:" + radius + ":" + thickness;
    }

    @Override
    public double boundingRadius() {
        return radius;
    }

    @Override
    public boolean contains(double dx, double dy, double dz)
    {
        double d2 = dx * dx + dy * dy + dz * dz;
        double inner = radius - thickness;
        return d2 <= (double) radius * radius && d2 > inner * inner;
    }

    @Override
    public void debugDrawOriented(com.hypixel.hytale.server.core.universe.world.World world,
                                  org.joml.Vector3d center,
                                  double rx, double ry, double rz,
                                  double ux, double uy, double uz,
                                  double fx, double fy, double fz,
                                  org.joml.Vector3f color)
    {
        // Hollow: outer boundary + inner boundary — points between the two spheres detect.
        AbilityDebug.sphere(world, center, radius, color);
        if (thickness < radius)
            AbilityDebug.sphere(world, center, radius - thickness, color);
    }

    @Override
    public ShapeBlocks blocks()
    {
        if (blocks == null) blocks = Shapes.radialSlice(radius - thickness, radius);
        return blocks;
    }
}
