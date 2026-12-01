package me.antir.abilityframework.builtin.ability3.core.query;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.math.raycast.RaycastAABB;
import com.hypixel.hytale.math.shape.Box;
import com.hypixel.hytale.server.core.modules.debug.DebugUtils;
import com.hypixel.hytale.server.core.modules.entity.component.BoundingBox;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.ModelComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.util.TargetUtil;
import me.antir.abilityframework.builtin.ability3.component.construct.ConstructFilter;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.debug.AbilityDebug;
import me.antir.abilityframework.builtin.ability3.world.BlockOps;
import org.joml.Vector3d;
import org.joml.Vector3i;
import org.joml.Vector4d;

import java.util.ArrayList;
import java.util.List;

/**
 * Framework-native crosshair ray: starts at the caster's EYE and honors the Filter.
 * Exists because the engine "Raycast" selector starts at the entity's FEET (hits land
 * a body-height below the crosshair) and silently IGNORES the entity filter predicate
 * — it reports only the single nearest bounding-boxed entity, so "the arcane_blue
 * construct I'm aiming at" can lose to whatever else is closer. Use this whenever a
 * query means "what is under the crosshair".
 *
 * <pre>{ "Type": "Ray", "Distance": 30, "HitRadius": 0.75,
 *   "Filter": { "OwnedByCaster": true, "Group": "arcane_blue" } }</pre>
 *
 * Targets without a BoundingBox count as a default body box. Solid blocks cap the ray
 * unless {@code "ThroughBlocks": true}. Nearest hits win, up to MaxTargets (default 1).
 *
 * <p>{@code "Shape"} picks how HitRadius forgives: {@code "Cylinder"} (default) is the
 * directional perpendicular tolerance described above; {@code "Box"} reproduces the native
 * Stab selector — every target box inflated by HitRadius on all axes, symmetric. Debug
 * draws the real envelope for whichever shape is active.
 */
public class RayQuery implements TargetQuery
{
    public static final BuilderCodec<RayQuery> CODEC = BuilderCodec.builder(RayQuery.class, RayQuery::new)
        .append(new KeyedCodec<>("Distance", ScaledFloat.CODEC), (q, v) -> q.distance = v, q -> q.distance)
        .add()
        .append(new KeyedCodec<>("HitRadius", ScaledFloat.CODEC), (q, v) -> q.hitRadius = v, q -> q.hitRadius)
        .documentation("Expands every target box by this much — forgiving aim for grabs.")
        .add()
        .append(new KeyedCodec<>("Filter", ConstructFilter.CODEC), (q, v) -> q.filter = v, q -> q.filter)
        .add()
        .append(new KeyedCodec<>("ThroughBlocks", Codec.BOOLEAN), (q, v) -> q.throughBlocks = v, q -> q.throughBlocks)
        .documentation("True = solid blocks do not cap the ray.")
        .add()
        .append(new KeyedCodec<>("HitFluids", Codec.BOOLEAN), (q, v) -> q.hitFluids = v, q -> q.hitFluids)
        .documentation("True = a fluid (water/lava/…) also caps the ray, like a solid block. Ignored when ThroughBlocks is true.")
        .add()
        .append(new KeyedCodec<>("MaxTargets", ScaledFloat.CODEC), (q, v) -> q.maxTargets = v, q -> q.maxTargets)
        .documentation("Nearest-first hit count (default 1).")
        .add()
        .append(new KeyedCodec<>("Shape", Codec.STRING), (q, v) -> q.shape = v, q -> q.shape)
        .documentation("How HitRadius forgives aim: \"Cylinder\" (default) = perpendicular tolerance around the "
                + "aim line, DIRECTIONAL (only targets ahead — can't hit what you merely stand next to); "
                + "\"Box\" = the native Stab-selector shape, every target box inflated by HitRadius on all "
                + "axes, symmetric. Debug draws the matching envelope.")
        .add()
        .build();

    private ScaledFloat distance = ScaledFloat.of(16.0f);
    private ScaledFloat hitRadius = ScaledFloat.of(0.0f);
    private ConstructFilter filter;
    private boolean throughBlocks;
    private boolean hitFluids;
    private ScaledFloat maxTargets = ScaledFloat.of(1);
    private String shape = "Cylinder";
    private transient boolean boxShape;

    public RayQuery() {}

    /** Code-authoring: {@code new RayQuery(ScaledFloat.of(6f), 1.0f)}. */
    public RayQuery(ScaledFloat distance, float hitRadius) { this.distance = distance; this.hitRadius = ScaledFloat.of(hitRadius); }

    public RayQuery filter(ConstructFilter filter) { this.filter = filter; return this; }
    public RayQuery throughBlocks(boolean throughBlocks) { this.throughBlocks = throughBlocks; return this; }
    public RayQuery hitFluids(boolean hitFluids) { this.hitFluids = hitFluids; return this; }
    public RayQuery maxTargets(int maxTargets) { this.maxTargets = ScaledFloat.of(maxTargets); return this; }
    public RayQuery boxShape(boolean box) { this.shape = box ? "Box" : "Cylinder"; this.boxShape = box; return this; }

    @Override
    public void link(LinkContext ctx)
    {
        distance.resolve(ctx, "Distance");
        distance.validateRange(ctx, "Distance", 0.1f, 512.0f);
        hitRadius.resolve(ctx, "HitRadius");
        maxTargets.resolve(ctx, "MaxTargets");
        switch (shape)
        {
            case "Cylinder" -> boxShape = false;
            case "Box" -> boxShape = true;
            default -> ctx.error("Ray Shape must be \"Cylinder\" or \"Box\", got \"" + shape + "\"");
        }
    }

    @Override
    public void gather(AbilityContext ctx)
    {
        float hitRadius = this.hitRadius.value(ctx);
        int maxTargets = (int) Math.round(this.maxTargets.value(ctx));
        Ref<EntityStore> anchor = anchorRef(ctx);
        TransformComponent transform = ctx.commandBuffer.getComponent(anchor, TransformComponent.getComponentType());
        HeadRotation head = ctx.commandBuffer.getComponent(anchor, HeadRotation.getComponentType());
        if (transform == null || head == null) return;

        Vector3d origin = new Vector3d(transform.getPosition());
        ModelComponent model = ctx.commandBuffer.getComponent(anchor, ModelComponent.getComponentType());
        if (model != null) origin.add(0.0, model.getModel().getEyeHeight(anchor, ctx.commandBuffer), 0.0);

        Vector3d dir = new Vector3d(head.getDirection());
        if (dir.lengthSquared() < 1.0e-9) return;
        dir.normalize();

        double maxT = Math.max(0.0, ctx.scaled(distance));
        if (!throughBlocks)
        {
            int airId = BlockOps.airBlockId();
            boolean stopOnFluid = hitFluids;
            Vector3i block = TargetUtil.getTargetBlock(ctx.world, (blockId, fluidId) -> blockId != airId || (stopOnFluid && fluidId != 0),
                origin.x, origin.y, origin.z, dir.x, dir.y, dir.z, maxT);
            if (block != null)
            {
                double t = RaycastAABB.intersect(block.x, block.y, block.z,
                    block.x + 1.0, block.y + 1.0, block.z + 1.0,
                    origin.x, origin.y, origin.z, dir.x, dir.y, dir.z);
                if (Double.isFinite(t) && t >= 0.0) maxT = Math.min(maxT, t);
            }
        }

        Vector3d mid = new Vector3d(origin).fma(maxT * 0.5, dir);
        double searchRadius = maxT * 0.5 + hitRadius + 3.0;
        List<Ref<EntityStore>> candidates = new ArrayList<>();
        EntityScan.nearby(ctx.commandBuffer, mid, searchRadius, EntityScan.Scope.Tangible, candidates::add,
            candidate -> !AbilityContext.sameEntity(candidate, ctx.caster)
                && !AbilityContext.sameEntity(candidate, ctx.self));

        List<double[]> hits = new ArrayList<>(4); // {t, candidateIndex}
        for (int i = 0; i < candidates.size(); i++)
        {
            Ref<EntityStore> candidate = candidates.get(i);
            if (filter != null && !filter.test(ctx, candidate)) continue;

            TransformComponent candidateTransform = ctx.commandBuffer.getComponent(candidate, TransformComponent.getComponentType());
            if (candidateTransform == null) continue;

            Vector3d position = candidateTransform.getPosition();
            BoundingBox boundingBox = ctx.commandBuffer.getComponent(candidate, BoundingBox.getComponentType());
            double minX;
            double minY;
            double minZ;
            double maxX;
            double maxY;
            double maxZ;
            if (boundingBox != null)
            {
                Box box = boundingBox.getBoundingBox();
                minX = position.x + box.getMin().x;
                minY = position.y + box.getMin().y;
                minZ = position.z + box.getMin().z;
                maxX = position.x + box.getMax().x;
                maxY = position.y + box.getMax().y;
                maxZ = position.z + box.getMax().z;
            }
            else
            {
                minX = position.x - 0.4;
                minY = position.y;
                minZ = position.z - 0.4;
                maxX = position.x + 0.4;
                maxY = position.y + 1.8;
                maxZ = position.z + 0.4;
            }
            double t = boxShape
                ? rayInflatedBoxHit(origin, dir, maxT, minX, minY, minZ, maxX, maxY, maxZ, hitRadius)
                : rayBoxHit(origin, dir, maxT, minX, minY, minZ, maxX, maxY, maxZ, hitRadius);
            if (Double.isFinite(t)) hits.add(new double[] {t, i});
        }
        hits.sort((a, b) -> Double.compare(a[0], b[0]));

        Vector4d hitLocation = new Vector4d();
        // min(maxTargets, hits) — and 0 when nothing was hit (clamp(.,1,0) would throw min>max).
        int count = Math.min(Math.max(1, maxTargets), hits.size());
        for (int i = 0; i < count; i++)
        {
            double t = hits.get(i)[0];
            Ref<EntityStore> target = candidates.get((int) hits.get(i)[1]);
            hitLocation.set(origin.x + dir.x * t, origin.y + dir.y * t, origin.z + dir.z * t, 1.0);
            ctx.addTarget(target, hitLocation);
            if (AbilityDebug.enabled()) AbilityDebug.marker(ctx.world, new Vector3d(hitLocation.x, hitLocation.y, hitLocation.z), DebugUtils.COLOR_RED);
        }
        if (AbilityDebug.enabled()) debugEnvelope(ctx, origin, dir, maxT, hitRadius);
    }

    /**
     * Draws the ACTUAL detection volume, not just the centerline: the cyan line is the exact
     * ray; with a HitRadius the yellow envelope is ONE real engine debug shape — the oriented
     * Cube (box mode) or oriented Cylinder (cylinder mode) that the swept volume actually is,
     * same primitives the engine's own selector debug renders. Keeping the drawn shape honest
     * is the point: a thin line over a 0.55 tolerance reads as "it hit outside the debug shape".
     */
    private void debugEnvelope(AbilityContext ctx, Vector3d origin, Vector3d dir, double maxT, float radius)
    {
        // One fresh palette color per cast, like the native selector debug — successive
        // envelopes stay tellable apart.
        org.joml.Vector3f color = AbilityDebug.nextColor();
        Vector3d end = new Vector3d(origin).fma(maxT, dir);
        AbilityDebug.line(ctx.world, origin, end, color);
        if (radius <= 0.0f) return;

        Vector3d right = new Vector3d(dir).cross(0.0, 1.0, 0.0);
        if (right.lengthSquared() < 1.0e-6) right.set(dir).cross(1.0, 0.0, 0.0);
        right.normalize();
        Vector3d up = new Vector3d(right).cross(dir).normalize();
        Vector3d mid = new Vector3d(origin).fma(maxT * 0.5, dir);

        if (boxShape)
            AbilityDebug.orientedBox(ctx.world, mid,
                right.x, right.y, right.z, up.x, up.y, up.z, dir.x, dir.y, dir.z,
                radius * 2.0, radius * 2.0, maxT, color);
        else
            // Cylinder axis = the ray: the debug cylinder's own axis is its local Y, so feed
            // the ray direction as the frame's up vector.
            AbilityDebug.orientedCylinder(ctx.world, mid,
                right.x, right.y, right.z, dir.x, dir.y, dir.z, up.x, up.y, up.z,
                radius, maxT, color);
    }

    /**
     * Box-mode hit: the native Stab-selector shape — the target's AABB inflated by
     * {@code radius} on every axis, then a plain slab test. SYMMETRIC on purpose (an
     * entity brushing the padded ray counts from any angle), so prefer Cylinder mode for
     * grabs where the directional guard matters.
     */
    private static double rayInflatedBoxHit(Vector3d o, Vector3d d, double maxT,
                                            double minX, double minY, double minZ,
                                            double maxX, double maxY, double maxZ, double radius)
    {
        minX -= radius; minY -= radius; minZ -= radius;
        maxX += radius; maxY += radius; maxZ += radius;
        if (o.x >= minX && o.x <= maxX && o.y >= minY && o.y <= maxY && o.z >= minZ && o.z <= maxZ) return 0.0;
        double t = RaycastAABB.intersect(minX, minY, minZ, maxX, maxY, maxZ, o.x, o.y, o.z, d.x, d.y, d.z);
        return Double.isFinite(t) && t >= 0.0 && t <= maxT ? t : Double.NaN;
    }

    /**
     * Ray-vs-box hit with {@code radius} applied as a PERPENDICULAR tolerance around the aim line —
     * not an AABB inflation. Returns the hit distance {@code t} in {@code [0, maxT]}, or {@code NaN}.
     *
     * <p>Three tiers: (1) origin inside the real box → {@code t = 0} (genuinely overlapping); (2) the
     * ray pierces the real box → the slab entry-t (precise aim); (3) otherwise the aim segment passes
     * within {@code radius} of the box → forgiving aim. Crucially tier 3 is DIRECTIONAL: an entity you
     * are standing next to but not looking at projects to {@code t≈0} with a large box distance, so it
     * does not falsely register — the failure mode of expanding the box symmetrically.
     */
    private static double rayBoxHit(Vector3d o, Vector3d d, double maxT,
                                    double minX, double minY, double minZ,
                                    double maxX, double maxY, double maxZ, double radius)
    {
        if (o.x >= minX && o.x <= maxX && o.y >= minY && o.y <= maxY && o.z >= minZ && o.z <= maxZ) return 0.0;

        double t = RaycastAABB.intersect(minX, minY, minZ, maxX, maxY, maxZ, o.x, o.y, o.z, d.x, d.y, d.z);
        if (Double.isFinite(t) && t >= 0.0 && t <= maxT) return t;

        if (radius <= 0.0) return Double.NaN;
        double cx = (minX + maxX) * 0.5, cy = (minY + maxY) * 0.5, cz = (minZ + maxZ) * 0.5;
        double proj = (cx - o.x) * d.x + (cy - o.y) * d.y + (cz - o.z) * d.z;
        // Only forgive targets genuinely AHEAD on the aim line. Without this, an entity beside/behind
        // you projects to proj<=0, the tolerance collapses to a radius-sphere around the eye, and you
        // grab anything you're merely standing next to — the "grabbed something the ray missed" bug.
        if (proj <= 0.0) return Double.NaN;
        if (proj > maxT) proj = maxT;
        double px = o.x + d.x * proj, py = o.y + d.y * proj, pz = o.z + d.z * proj;
        double qx = px < minX ? minX : (px > maxX ? maxX : px);
        double qy = py < minY ? minY : (py > maxY ? maxY : py);
        double qz = pz < minZ ? minZ : (pz > maxZ ? maxZ : pz);
        double dx = px - qx, dy = py - qy, dz = pz - qz;
        return dx * dx + dy * dy + dz * dz <= radius * radius ? proj : Double.NaN;
    }

    /** Construct-run lists aim from the construct when it can host a ray; else the caster. */
    private static Ref<EntityStore> anchorRef(AbilityContext ctx)
    {
        if (AbilityContext.sameEntity(ctx.self, ctx.caster)) return ctx.caster;
        boolean hostable = ctx.commandBuffer.getComponent(ctx.self, TransformComponent.getComponentType()) != null
            && ctx.commandBuffer.getComponent(ctx.self, HeadRotation.getComponentType()) != null;
        return hostable ? ctx.self : ctx.caster;
    }
}
