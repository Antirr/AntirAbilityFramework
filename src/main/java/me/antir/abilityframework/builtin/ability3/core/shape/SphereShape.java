package me.antir.abilityframework.builtin.ability3.core.shape;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.debug.AbilityDebug;

/** A solid ball: {"Type": "Sphere", "Radius": 3.0}. Block view = radial-family prefix. */
public class SphereShape implements Shape
{
    public static final BuilderCodec<SphereShape> CODEC = BuilderCodec.builder(SphereShape.class, SphereShape::new)
        .append(new KeyedCodec<>("Radius", ScaledFloat.CODEC), (s, v) -> s.radiusSpec = v, s -> s.radiusSpec).add()
        .build();

    private ScaledFloat radiusSpec = ScaledFloat.of(2.0f);
    private float radius = 2.0f;
    private transient boolean variable;
    private transient ShapeBlocks blocks;

    public SphereShape() {}

    public SphereShape(float radius)
    {
        this.radius = radius;
        this.radiusSpec = ScaledFloat.of(radius);
    }

    /** Runtime resize (a live area following its construct, e.g. a barrier radius vow);
     *  invalidates the cached block slice. */
    public void setRadius(float radius)
    {
        this.radius = radius;
        this.radiusSpec = ScaledFloat.of(radius);
        this.blocks = null;
    }

    @Override
    public void link(LinkContext ctx)
    {
        radiusSpec.resolve(ctx, "Radius");
        if (radiusSpec.isCalculator())
        {
            // Runtime radius (a charge formula / inline calculator): this instance stays a
            // placeholder; the concrete sphere is interned per execution in resolveVariant.
            variable = true;
            return;
        }
        radius = radiusSpec.get(1);
        if (radius <= 0.0f || radius > Shapes.MAX_BLOCK_RADIUS) ctx.error("Radius must be in (0, " + Shapes.MAX_BLOCK_RADIUS + "]");
    }

    @Override
    public boolean isContextVariable()
    {
        return variable;
    }

    @Override
    public Shape resolveVariant(AbilityContext ctx)
    {
        if (!variable) return this;
        // Quarter-block quantization is invisible at block resolution and bounds the
        // intern cache to a few instances per distinct formula output range.
        float r = Math.round(radiusSpec.value(ctx) * 4.0f) / 4.0f;
        r = Math.max(0.25f, Math.min(Shapes.MAX_BLOCK_RADIUS, r));
        return Shapes.intern(new SphereShape(r));
    }

    @Override
    public String key() {
        return "sphere:" + radius;
    }

    @Override
    public double boundingRadius() {
        return radius;
    }

    @Override
    public boolean contains(double dx, double dy, double dz) {
        return dx * dx + dy * dy + dz * dz <= (double) radius * radius;
    }

    @Override
    public void debugDrawOriented(com.hypixel.hytale.server.core.universe.world.World world,
                                  org.joml.Vector3d center,
                                  double rx, double ry, double rz,
                                  double ux, double uy, double uz,
                                  double fx, double fy, double fz,
                                  org.joml.Vector3f color)
    {
        AbilityDebug.sphere(world, center, radius, color);
    }

    @Override
    public ShapeBlocks blocks()
    {
        if (blocks == null) blocks = Shapes.radialSlice(0.0f, radius);
        return blocks;
    }
}
