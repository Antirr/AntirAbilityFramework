package me.antir.abilityframework.builtin.ability3.core.shape;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloatArray;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.debug.AbilityDebug;

import java.util.Arrays;

/**
 * An axis-aligned box centered on the origin: {"Type": "Box", "Size": [5, 3, 5]}
 * (full extents in blocks). Owns its baked array, sorted center-out.
 */
public class BoxShape implements Shape
{
    public static final BuilderCodec<BoxShape> CODEC = BuilderCodec.builder(BoxShape.class, BoxShape::new)
        .append(new KeyedCodec<>("Size", ScaledFloatArray.CODEC), (s, v) -> s.sizeSpec = v, s -> s.sizeSpec).add()
        .build();

    private ScaledFloatArray sizeSpec = ScaledFloatArray.of(3.0f, 3.0f, 3.0f);
    private float[] size = {3.0f, 3.0f, 3.0f};
    private transient boolean variable;
    private transient ShapeBlocks blocks;

    public BoxShape() {}

    public BoxShape(float x, float y, float z)
    {
        this.size = new float[] {x, y, z};
        this.sizeSpec = ScaledFloatArray.of(x, y, z);
    }

    @Override
    public void link(LinkContext ctx)
    {
        sizeSpec.resolve(ctx, "Size", true);
        if (sizeSpec.length() != 3)
        {
            ctx.error("Size must be [x, y, z]");
            return;
        }
        variable = sizeSpec.anyRuntime();
        size = sizeSpec.values();
        for (int i = 0; i < 3; i++)
        {
            // Runtime components have no baked constant; they clamp per execution instead.
            if (sizeSpec.isRuntime(i)) continue;
            if (size[i] <= 0.0f || size[i] > Shapes.MAX_BLOCK_RADIUS * 2)
            {
                ctx.error("Size components must be in (0, " + Shapes.MAX_BLOCK_RADIUS * 2 + "]");
                return;
            }
        }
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
        return Shapes.intern(new BoxShape(component(ctx, 0), component(ctx, 1), component(ctx, 2)));
    }

    /** Runtime components quantize to half blocks (bounding the bake cache); static ones pass through. */
    private float component(AbilityContext ctx, int i)
    {
        if (!sizeSpec.isRuntime(i)) return size[i];
        float v = Math.round(sizeSpec.value(ctx, i) * 2.0f) / 2.0f;
        return Math.max(0.5f, Math.min(Shapes.MAX_BLOCK_RADIUS * 2, v));
    }

    @Override
    public String key() {
        return "box:" + size[0] + ":" + size[1] + ":" + size[2];
    }

    @Override
    public double boundingRadius()
    {
        double hx = size[0] / 2.0;
        double hy = size[1] / 2.0;
        double hz = size[2] / 2.0;
        return Math.sqrt(hx * hx + hy * hy + hz * hz);
    }

    @Override
    public void worldAABB(double ox, double oy, double oz, Aabb out) {
        out.setCenterExtents(ox, oy, oz, size[0] / 2.0, size[1] / 2.0, size[2] / 2.0);
    }

    @Override
    public boolean contains(double dx, double dy, double dz) {
        return Math.abs(dx) <= size[0] / 2.0 && Math.abs(dy) <= size[1] / 2.0 && Math.abs(dz) <= size[2] / 2.0;
    }

    @Override
    public void debugDrawOriented(com.hypixel.hytale.server.core.universe.world.World world,
                                  org.joml.Vector3d center,
                                  double rx, double ry, double rz,
                                  double ux, double uy, double uz,
                                  double fx, double fy, double fz,
                                  org.joml.Vector3f color)
    {
        AbilityDebug.orientedBox(world, center,
            rx, ry, rz, ux, uy, uz, fx, fy, fz, size[0], size[1], size[2], color);
    }

    @Override
    public ShapeBlocks blocks()
    {
        if (blocks == null)
        {
            blocks = Shapes.bake(key(), () ->
            {
                int hx = (int) Math.floor(size[0] / 2.0f);
                int hy = (int) Math.floor(size[1] / 2.0f);
                int hz = (int) Math.floor(size[2] / 2.0f);
                int count = (2 * hx + 1) * (2 * hy + 1) * (2 * hz + 1);
                long[] entries = new long[count];
                int n = 0;
                for (int x = -hx; x <= hx; x++)
                    for (int y = -hy; y <= hy; y++)
                        for (int z = -hz; z <= hz; z++)
                        {
                            int distBits = Float.floatToIntBits((float) Math.sqrt(x * x + y * y + z * z));
                            entries[n++] = ((long) distBits << 32) | (ShapeBlocks.pack(x, y, z) & 0xFFFFFFFFL);
                        }
                Arrays.sort(entries);
                int[] packed = new int[n];
                for (int i = 0; i < n; i++)
                    packed[i] = (int) entries[i];
                return new ShapeBlocks(packed, 0, n);
            });
        }
        return blocks;
    }
}
