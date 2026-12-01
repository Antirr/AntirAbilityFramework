package me.antir.abilityframework.builtin.ability3.core.shape;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.debug.AbilityDebug;

import java.util.Arrays;

/**
 * A flat cylinder: {"Type": "Disc", "Radius": 4.0, "Height": 1.0}. Owns its baked
 * array, sorted center-out in the plane.
 */
public class DiscShape implements Shape
{
    public static final BuilderCodec<DiscShape> CODEC = BuilderCodec.builder(DiscShape.class, DiscShape::new)
        .append(new KeyedCodec<>("Radius", ScaledFloat.CODEC), (s, v) -> s.radiusSpec = v, s -> s.radiusSpec).add()
        .append(new KeyedCodec<>("Height", ScaledFloat.CODEC), (s, v) -> s.heightSpec = v, s -> s.heightSpec).add()
        .build();

    private ScaledFloat radiusSpec = ScaledFloat.of(3.0f);
    private ScaledFloat heightSpec = ScaledFloat.of(1.0f);
    private float radius = 3.0f;
    private float height = 1.0f;
    private transient ShapeBlocks blocks;

    @Override
    public void link(LinkContext ctx)
    {
        radiusSpec.resolve(ctx, "Radius");
        radius = radiusSpec.get(1);
        heightSpec.resolve(ctx, "Height");
        height = heightSpec.get(1);
        if (radius <= 0.0f || radius > Shapes.MAX_BLOCK_RADIUS) ctx.error("Radius must be in (0, " + Shapes.MAX_BLOCK_RADIUS + "]");
        if (height <= 0.0f || height > Shapes.MAX_BLOCK_RADIUS * 2) ctx.error("Height must be in (0, " + Shapes.MAX_BLOCK_RADIUS * 2 + "]");
    }

    @Override
    public String key() {
        return "disc:" + radius + ":" + height;
    }

    @Override
    public double boundingRadius()
    {
        double hy = height / 2.0;
        return Math.sqrt((double) radius * radius + hy * hy);
    }

    @Override
    public void worldAABB(double ox, double oy, double oz, Aabb out) {
        out.setCenterExtents(ox, oy, oz, radius, height / 2.0, radius);
    }

    @Override
    public boolean contains(double dx, double dy, double dz) {
        return Math.abs(dy) <= height / 2.0 && dx * dx + dz * dz <= (double) radius * radius;
    }

    @Override
    public void debugDrawOriented(com.hypixel.hytale.server.core.universe.world.World world,
                                  org.joml.Vector3d center,
                                  double rx, double ry, double rz,
                                  double ux, double uy, double uz,
                                  double fx, double fy, double fz,
                                  org.joml.Vector3f color)
    {
        // The disc's flat axis is its local Y = the frame's up vector.
        AbilityDebug.orientedCylinder(world, center,
            rx, ry, rz, ux, uy, uz, fx, fy, fz, radius, height, color);
    }

    @Override
    public ShapeBlocks blocks()
    {
        if (blocks == null)
        {
            blocks = Shapes.bake(key(), () ->
            {
                int ri = (int) Math.ceil(radius);
                int hy = Math.max(0, (int) Math.floor(height / 2.0f));
                float r2 = radius * radius;
                long[] entries = new long[(2 * ri + 1) * (2 * ri + 1) * (2 * hy + 1)];
                int n = 0;
                for (int x = -ri; x <= ri; x++)
                    for (int z = -ri; z <= ri; z++)
                        if (x * x + z * z <= r2)
                            for (int y = -hy; y <= hy; y++)
                            {
                                int distBits = Float.floatToIntBits((float) Math.sqrt(x * x + z * z));
                                entries[n++] = ((long) distBits << 32) | (ShapeBlocks.pack(x, y, z) & 0xFFFFFFFFL);
                            }
                Arrays.sort(entries, 0, n);
                int[] packed = new int[n];
                for (int i = 0; i < n; i++)
                    packed[i] = (int) entries[i];
                return new ShapeBlocks(packed, 0, n);
            });
        }
        return blocks;
    }
}
