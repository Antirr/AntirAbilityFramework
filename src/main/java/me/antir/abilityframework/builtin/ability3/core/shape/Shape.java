package me.antir.abilityframework.builtin.ability3.core.shape;

import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.debug.AbilityDebug;

/**
 * A volume definition with two compiled views (design doc 8.6): an analytic containment
 * predicate (entity queries — parameters only, nothing baked) and a lazily-baked,
 * center-out-sorted block-offset list (block ops — baked only if some block op uses the
 * shape). Shapes are structurally interned by {@link #key()}: identical shapes anywhere
 * across all packs resolve to the same instance, and equality is {@code ==}.
 */
public interface Shape
{
    /** Resolve/validate parameters; record problems on the context. */
    default void link(LinkContext ctx) {}

    /**
     * True when some dimension is runtime-dependent (a charge/chargeLevel formula or inline
     * calculator): this instance is then only a placeholder — it is never interned, and block
     * ops must fetch the execution's concrete shape via {@link #resolveVariant}.
     */
    default boolean isContextVariable() {
        return false;
    }

    /**
     * The concrete shape for this execution: static shapes return {@code this}; a
     * context-variable shape evaluates its runtime dimensions against {@code ctx}, quantizes
     * them (bounding the intern/bake caches), and returns the interned concrete instance.
     */
    default Shape resolveVariant(AbilityContext ctx) {
        return this;
    }

    /** Canonical value key for structural interning, e.g. {@code "sphere:2.0"}. */
    String key();

    /** Radius of the bounding sphere around the shape's origin. */
    double boundingRadius();

    /**
     * Conservative broad-phase query radius from the shape's origin — the largest distance to any
     * contained point, used to size a spatial-index / EntityScan query before the exact
     * {@link #contains} test (mirrors TriggerVolumeShape.getMaxDistanceFromOrigin). Equals
     * {@link #boundingRadius()} for origin-centered shapes (every shape here); an offset shape
     * would override to add its offset.
     */
    default double maxDistanceFromOrigin() {
        return boundingRadius();
    }

    /**
     * Writes this shape's world-space AABB (origin at {@code ox,oy,oz}) into {@code out},
     * allocation-free. The default is the cube bounding {@link #maxDistanceFromOrigin()}; shapes
     * with anisotropic extents (box, disc, slab) override for a tighter fit.
     */
    default void worldAABB(double ox, double oy, double oz, Aabb out) {
        double r = maxDistanceFromOrigin();
        out.setCenterExtents(ox, oy, oz, r, r, r);
    }

    /** Containment test for an offset relative to the shape's origin. */
    boolean contains(double dx, double dy, double dz);

    /** The packed block-offset view, baked on first use. */
    ShapeBlocks blocks();

    /**
     * Draws this shape's TRUE detection volume centered at {@code center}, exactly as
     * {@link #contains} tests it (world-axis-aligned — the Area occupancy orientation).
     * The default bounding sphere is only for shapes without a faithful primitive; every
     * concrete shape here overrides with its real geometry.
     */
    default void debugDraw(com.hypixel.hytale.server.core.universe.world.World world,
                           org.joml.Vector3d center, org.joml.Vector3f color)
    {
        debugDrawOriented(world, center, 1, 0, 0, 0, 1, 0, 0, 0, 1, color);
    }

    /**
     * Draws the detection volume in an arbitrary orthonormal frame ({@code right/up/forward}
     * unit axes) — how a projectile HitShape is actually evaluated (velocity+roll frame,
     * local +Z = flight direction). Default: the bounding sphere (orientation-free).
     */
    default void debugDrawOriented(com.hypixel.hytale.server.core.universe.world.World world,
                                   org.joml.Vector3d center,
                                   double rx, double ry, double rz,
                                   double ux, double uy, double uz,
                                   double fx, double fy, double fz,
                                   org.joml.Vector3f color)
    {
        AbilityDebug.sphere(world, center, boundingRadius(), color);
    }
}
