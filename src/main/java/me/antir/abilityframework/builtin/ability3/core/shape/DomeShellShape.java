package me.antir.abilityframework.builtin.ability3.core.shape;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.debug.AbilityDebug;

/**
 * The upper half of a sphere shell: {"Type": "DomeShell", "Radius": 6.0, "Thickness": 1.0}.
 * Not radially symmetric in y, so it owns its baked array (interned by key).
 */
public class DomeShellShape extends SphereShellShape
{
    public static final BuilderCodec<DomeShellShape> CODEC = BuilderCodec.builder(DomeShellShape.class, DomeShellShape::new, SphereShellShape.CODEC).build();

    private transient ShapeBlocks domeBlocks;

    @Override
    public String key() {
        return "domeshell:" + radius + ":" + thickness;
    }

    @Override
    public boolean contains(double dx, double dy, double dz) {
        return dy >= 0.0 && super.contains(dx, dy, dz);
    }

    @Override
    public void debugDrawOriented(com.hypixel.hytale.server.core.universe.world.World world,
                                  org.joml.Vector3d center,
                                  double rx, double ry, double rz,
                                  double ux, double uy, double uz,
                                  double fx, double fy, double fz,
                                  org.joml.Vector3f color)
    {
        // Shell boundaries plus a thin equator slab marking the dy >= 0 cut: only the
        // upper halves of the two spheres detect.
        super.debugDrawOriented(world, center, rx, ry, rz, ux, uy, uz, fx, fy, fz, color);
        AbilityDebug.orientedCylinder(world, center,
            rx, ry, rz, ux, uy, uz, fx, fy, fz, radius, 0.02, color);
    }

    @Override
    public ShapeBlocks blocks()
    {
        if (domeBlocks == null)
        {
            domeBlocks = Shapes.bake(key(), () ->
            {
                ShapeBlocks shell = super.blocks();
                int[] source = shell.packed();
                int[] filtered = new int[shell.count()];
                int count = 0;
                for (int i = shell.start(); i < shell.end(); i++)
                    if (ShapeBlocks.unpackY(source[i]) >= 0)
                        filtered[count++] = source[i];

                return new ShapeBlocks(java.util.Arrays.copyOf(filtered, count), 0, count);
            });
        }
        return domeBlocks;
    }
}
