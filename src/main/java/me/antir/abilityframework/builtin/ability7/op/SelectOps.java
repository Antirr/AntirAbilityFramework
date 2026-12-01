package me.antir.abilityframework.builtin.ability7.op;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.spatial.SpatialResource;
import com.hypixel.hytale.server.core.modules.collision.CollisionModule;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.world.Blocks;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.runtime.HitMemory;
import me.antir.abilityframework.builtin.ability7.world.BlockShape;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.component.OwnedRoster;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.Formula;
import me.antir.abilityframework.builtin.ability7.expr.Symbol;
import me.antir.abilityframework.builtin.ability7.ext.AbilityExtensions;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import me.antir.abilityframework.builtin.ability7.runtime.Op;
import org.joml.Vector3d;

import javax.annotation.Nullable;
import java.util.List;

/**
 * {@code Select} fills the block's target buffer; every following op applies to every target (D3).
 *
 * <pre>
 * { "Select": "Self" }                         // Self | Owner | Caster | Target
 * { "Select": { "Sphere": "Radius + 0.5 * Charge", "Inner": 2, "Filter": "Hostile", "Limit": 12, "Sort": "Nearest" } }
 * { "Select": { "Sphere": 2.5, "Cone": 90, "Filter": "Hostile" } }   // a 90° wedge in front of Center
 * { "Select": { "Ray": 8, "Width": 0.5, "Limit": 1 } }   // along Center's look, nearest first
 * { "Select": { "Group": "Blue" } }            // the owner's entities of a roster group
 * { "Select": { "Ref": "Held" } }              // a named ref on the ability instance
 * { "Select": { "Source": "SureHit", "Sphere": 30 } }   // an extension source
 * { "Select": { "Ray": 22, "Limit": 4, "Until": "Target.Arcane.Blocking" } }   // stops at the first body that answers it
 * </pre>
 * {@code Center} (Self, Owner, Target) picks where a sphere is measured from; {@code Add: true} keeps
 * the targets already selected. {@code Until} is asked of each target in order (after the filter and the sort,
 * before the limit): the first that answers it is kept and nothing after it is.
 */
public final class SelectOps
{
    private SelectOps() {}

    public static final class SelectSpec implements OpSpec
    {
        public static final BuilderCodec<SelectSpec> CODEC = BuilderCodec.builder(SelectSpec.class, SelectSpec::new)
            .append(new KeyedCodec<>("Of", Codec.STRING), (s, v) -> s.of = v, s -> s.of).add()
            .append(new KeyedCodec<>("Sphere", Formula.CODEC), (s, v) -> s.sphere = v, s -> s.sphere).add()
            .append(new KeyedCodec<>("Inner", Formula.CODEC), (s, v) -> s.inner = v, s -> s.inner).add()
            .append(new KeyedCodec<>("Cone", Formula.CODEC), (s, v) -> s.cone = v, s -> s.cone).add()
            .append(new KeyedCodec<>("Ray", Formula.CODEC), (s, v) -> s.ray = v, s -> s.ray).add()
            .append(new KeyedCodec<>("Width", Formula.CODEC), (s, v) -> s.width = v, s -> s.width).add()
            .append(new KeyedCodec<>("Center", Codec.STRING), (s, v) -> s.center = v, s -> s.center).add()
            .append(new KeyedCodec<>("Filter", Formula.CODEC), (s, v) -> s.filter = v, s -> s.filter).add()
            .append(new KeyedCodec<>("Limit", Formula.CODEC), (s, v) -> s.limit = v, s -> s.limit).add()
            .append(new KeyedCodec<>("Sort", Codec.STRING), (s, v) -> s.sort = v, s -> s.sort).add()
            .append(new KeyedCodec<>("Group", Codec.STRING), (s, v) -> s.group = v, s -> s.group).add()
            .append(new KeyedCodec<>("Ref", Codec.STRING), (s, v) -> s.ref = v, s -> s.ref).add()
            .append(new KeyedCodec<>("Source", Codec.STRING), (s, v) -> s.source = v, s -> s.source).add()
            .append(new KeyedCodec<>("Add", Codec.BOOLEAN), (s, v) -> s.add = v, s -> s.add).add()
            .append(new KeyedCodec<>("Shape", BlockShape.Spec.CODEC), (s, v) -> s.shape = v, s -> s.shape).add()
            .append(new KeyedCodec<>("LineOfSight", Codec.BOOLEAN), (s, v) -> s.lineOfSight = v, s -> s.lineOfSight).add()
            .append(new KeyedCodec<>("Once", Formula.CODEC), (s, v) -> s.once = v, s -> s.once).add()
            .append(new KeyedCodec<>("Blocks", Codec.STRING), (s, v) -> s.blocks = v, s -> s.blocks).add()
            .append(new KeyedCodec<>("Until", Formula.CODEC), (s, v) -> s.until = v, s -> s.until).add()
            .build();

        String of;
        Formula sphere, inner, cone, ray, width, filter, limit, once, until;
        String center, sort, group, ref, source, blocks;
        boolean add, lineOfSight;
        BlockShape.Spec shape;

        @Override
        public Op link(Linker l)
        {
            int subject = subject(l, of);
            int centerSubject = center == null ? Symbol.S_SELF : subject(l, center);
            Expr radius = l.optionalExpr(sphere);
            Expr innerR = l.optionalExpr(inner);
            Expr coneDeg = l.optionalExpr(cone);
            Expr rayLen = l.optionalExpr(ray);
            Expr rayWidth = l.expr(width, Expr.of(0.5f));
            if (rayLen != null && (radius != null || coneDeg != null)) l.error("Ray is its own shape; leave Sphere and Cone out");
            if (coneDeg != null && radius == null) l.error("Cone narrows a Sphere; give Sphere the reach");
            Expr keep = l.optionalExpr(filter);
            Expr max = l.optionalExpr(limit);
            int groupId = group != null ? l.intern(group) : -1;
            int refSlot = ref != null ? l.refSlot(ref) : -1;
            AbilityExtensions.SelectSource custom = null;
            if (source != null)
            {
                custom = Ability7.extensions().selectSource(source);
                if (custom == null) l.error("unknown select source '" + source + "'");
            }
            boolean nearest = "Nearest".equalsIgnoreCase(sort);
            boolean random = "Random".equalsIgnoreCase(sort);
            BlockShape volume = shape != null ? shape.link(l) : null;
            if (volume != null && (radius != null || rayLen != null)) l.error("Shape is its own volume; leave Sphere and Ray out");
            if (blocks != null && !blocks.equals("Stop") && !blocks.equals("Pass")) l.error("Blocks is Stop (a ray ends at the first solid block) or Pass");
            if (of == null && radius == null && rayLen == null && group == null && ref == null && custom == null && volume == null)
                l.error("Select needs one of: Of, Sphere, Ray, Shape, Group, Ref, Source");
            return new SelectOp(of != null ? subject : -1, centerSubject, radius, innerR, coneDeg, rayLen, rayWidth, keep, max, groupId, refSlot, custom, nearest, random, add,
                volume, lineOfSight, l.optionalExpr(once), "Stop".equals(blocks), l.optionalExpr(until));
        }

        private static int subject(Linker l, String name)
        {
            if (name == null) return Symbol.S_SELF;
            return switch (name)
            {
                case "Self" -> Symbol.S_SELF;
                case "Owner" -> Symbol.S_OWNER;
                case "Caster" -> Symbol.S_CASTER;
                case "Target" -> Symbol.S_TARGET;
                default ->
                {
                    l.error("unknown subject '" + name + "' (Self, Owner, Caster, Target)");
                    yield Symbol.S_SELF;
                }
            };
        }
    }

    record SelectOp(int of, int center, @Nullable Expr radius, @Nullable Expr inner, @Nullable Expr cone, @Nullable Expr ray, Expr rayWidth, @Nullable Expr filter, @Nullable Expr limit,
                    int group, int refSlot, @Nullable AbilityExtensions.SelectSource custom, boolean nearest, boolean random, boolean add,
                    @Nullable BlockShape volume, boolean lineOfSight, @Nullable Expr once, boolean blocksStop, @Nullable Expr until) implements Op
    {
        private static final ThreadLocal<BlockShape.Placed> PLACED = ThreadLocal.withInitial(BlockShape.Placed::new);
        private static final ThreadLocal<Vector3d> CENTER = ThreadLocal.withInitial(Vector3d::new);
        private static final ThreadLocal<Vector3d> AT = ThreadLocal.withInitial(Vector3d::new);
        private static final ThreadLocal<Vector3d> LOOK = ThreadLocal.withInitial(Vector3d::new);

        @Override
        public boolean run(EffectContext ctx)
        {
            // The current target (for Of: Target) must be read before the buffer is cleared.
            Ref<EntityStore> single = of >= 0 ? ctx.subject(of) : null;
            if (!add) ctx.clearTargets();
            if (of >= 0) ctx.addTarget(single);
            if (refSlot >= 0 && ctx.instance != null && refSlot < ctx.instance.refs.length) ctx.addTarget(ctx.instance.refs[refSlot]);
            if (group >= 0) selectGroup(ctx);
            if (radius != null || custom != null)
            {
                float r = radius != null ? radius.eval(ctx) : 0f;
                if (custom != null) custom.select(ctx, r);
                else sphere(ctx, r);
            }
            if (ray != null) ray(ctx, ray.eval(ctx));
            Vector3d from = null;
            if (volume != null)
            {
                BlockShape.Placed p = PLACED.get();
                if (volume.place(ctx, p))
                {
                    volume(ctx, p);
                    from = new Vector3d(p.cx, p.cy, p.cz);
                }
            }
            if (filter != null) ctx.filterTargets(filter);
            if (lineOfSight) lineOfSight(ctx, from);
            HitMemory memory = once != null ? memory(ctx) : null;
            if (memory != null) forget(ctx, memory);
            if (nearest) sortNearest(ctx);
            else if (random) shuffle(ctx);
            if (until != null) until(ctx);
            if (limit != null) ctx.limitTargets((int) limit.eval(ctx));
            if (memory != null)
            {
                long until = ctx.now + Math.max(1L, ctx.ticks(once.eval(ctx)));
                for (int i = 0; i < ctx.targetCount(); i++) memory.remember(ctx.targetAt(i), until, ctx.now);
            }
            return true;
        }

        /** Keeps the targets up to and including the first that answers {@link #until}. */
        private void until(EffectContext ctx)
        {
            Ref<EntityStore> saved = ctx.target;
            int n = ctx.targetCount();
            for (int i = 0; i < n; i++)
            {
                ctx.target = ctx.targetAt(i);
                if (!until.test(ctx)) continue;
                ctx.limitTargets(i + 1);
                break;
            }
            ctx.target = saved;
        }

        /** Points up a standing body tested against a volume: near the feet, the middle, the head. */
        private static final double[] BODY = { 0.1, 0.9, 1.7 };

        /** Entities with any of {@link #BODY} inside the placed figure (oriented, rolled, thin ones widened). */
        private void volume(EffectContext ctx, BlockShape.Placed p)
        {
            List<Ref<EntityStore>> found = SpatialResource.getThreadLocalReferenceList();
            ctx.store.getResource(CollisionModule.get().getTangibleEntitySpatialResourceType()).getSpatialStructure()
                .collect(new Vector3d(p.cx, p.cy, p.cz), p.reach() + 2.0, found);
            Vector3d at = AT.get();
            for (int i = 0; i < found.size(); i++)
            {
                Ref<EntityStore> r = found.get(i);
                if (r == null || !r.isValid() || !ctx.position(r, at)) continue;
                for (double h : BODY)
                {
                    if (!p.contains(at.x, at.y + h, at.z)) continue;
                    ctx.addTarget(r);
                    break;
                }
            }
        }

        /** Keeps the targets nothing solid stands between: from the volume's anchor, else the center's eyes. */
        private void lineOfSight(EffectContext ctx, @Nullable Vector3d from)
        {
            Vector3d eye = CENTER.get();
            if (from != null) eye.set(from);
            else if (ctx.position(ctx.subject(center), eye)) eye.y += EYE_HEIGHT;
            else return;
            com.hypixel.hytale.server.core.universe.world.World world = ctx.store.getExternalData().getWorld();
            Vector3d at = AT.get();
            int w = 0;
            for (int i = 0; i < ctx.targetCount(); i++)
            {
                Ref<EntityStore> t = ctx.targetAt(i);
                if (!ctx.position(t, at)) continue;
                at.y += BODY_HEIGHT;
                if (clear(world, eye, at)) ctx.keepTarget(w++, t);
            }
            ctx.limitTargets(w);
        }

        /** Whether the straight line between two points passes no solid block (quarter-block steps). */
        static boolean clear(com.hypixel.hytale.server.core.universe.world.World world, Vector3d a, Vector3d b)
        {
            double dx = b.x - a.x, dy = b.y - a.y, dz = b.z - a.z, len = Math.sqrt(dx * dx + dy * dy + dz * dz);
            int steps = (int) Math.ceil(len * 4);
            for (int s = 1; s < steps; s++)
            {
                double t = s / (double) steps;
                if (Blocks.isSolid(world, (int) Math.floor(a.x + dx * t), (int) Math.floor(a.y + dy * t), (int) Math.floor(a.z + dz * t))) return false;
            }
            return true;
        }

        /** How far a ray from {@code eye} along {@code dir} runs before a solid block, up to {@code length}. */
        static double openLength(com.hypixel.hytale.server.core.universe.world.World world, Vector3d eye, Vector3d dir, double length)
        {
            for (double t = 0.25; t <= length; t += 0.25)
            {
                if (Blocks.isSolid(world, (int) Math.floor(eye.x + dir.x * t), (int) Math.floor(eye.y + dir.y * t), (int) Math.floor(eye.z + dir.z * t))) return t;
            }
            return length;
        }

        /** The running entity's memory, else the cast lane's; null outside both. */
        @Nullable
        private static HitMemory memory(EffectContext ctx)
        {
            if (ctx.owned != null)
            {
                if (ctx.owned.struck == null) ctx.owned.struck = new HitMemory();
                return ctx.owned.struck;
            }
            return ctx.castLane != null ? ctx.castLane.struck : null;
        }

        private static void forget(EffectContext ctx, HitMemory memory)
        {
            int w = 0;
            for (int i = 0; i < ctx.targetCount(); i++)
            {
                Ref<EntityStore> t = ctx.targetAt(i);
                if (!memory.struck(t, ctx.now)) ctx.keepTarget(w++, t);
            }
            ctx.limitTargets(w);
        }

        private void selectGroup(EffectContext ctx)
        {
            if (ctx.owner == null || !ctx.owner.isValid()) return;
            OwnedRoster roster = ctx.access.getComponent(ctx.owner, Ability7.rosterType());
            if (roster == null) return;
            for (int i = 0; i < roster.count(); i++)
            {
                if (roster.group(i) == group) ctx.addTarget(roster.ref(i));
            }
        }

        private void sphere(EffectContext ctx, float r)
        {
            if (r <= 0f) return;
            Vector3d c = CENTER.get();
            if (!ctx.position(ctx.subject(center), c)) return;
            List<Ref<EntityStore>> found = SpatialResource.getThreadLocalReferenceList();
            ctx.store.getResource(CollisionModule.get().getTangibleEntitySpatialResourceType()).getSpatialStructure().collect(c, r, found);
            float rIn = inner != null ? inner.eval(ctx) : 0f;
            double r2 = (double) r * r, in2 = (double) rIn * rIn;
            Vector3d at = AT.get();
            // Cone: full angle in degrees around the center's flat facing; cos of the half angle to compare against.
            Vector3d look = LOOK.get();
            double minCos = -2;
            if (cone != null && ctx.facing(ctx.subject(center), look))
            {
                look.y = 0;
                double ll = look.length();
                if (ll > 1e-4)
                {
                    look.mul(1.0 / ll);
                    minCos = Math.cos(Math.toRadians(Math.max(0f, Math.min(360f, cone.eval(ctx))) * 0.5));
                }
            }
            for (int i = 0; i < found.size(); i++)
            {
                Ref<EntityStore> ref = found.get(i);
                if (ref == null || !ref.isValid() || !ctx.position(ref, at)) continue;
                double d2 = at.distanceSquared(c);
                if (d2 > r2 || d2 < in2) continue;
                if (minCos > -2)
                {
                    double dx = at.x - c.x, dz = at.z - c.z, dl = Math.sqrt(dx * dx + dz * dz);
                    if (dl > 0.3 && (dx * look.x + dz * look.z) / dl < minCos) continue;
                }
                ctx.addTarget(ref);
            }
        }

        /**
         * Entities along the look of {@code Center} out to {@code length}, nearest along the ray first:
         * anything whose body (a point a little above its feet) passes within {@code Width} of it. The
         * center itself is never hit. Blocks do not stop the ray.
         */
        private void ray(EffectContext ctx, float length)
        {
            if (length <= 0f) return;
            Ref<EntityStore> from = ctx.subject(center);
            Vector3d eye = CENTER.get(), dir = LOOK.get(), at = AT.get();
            if (!ctx.position(from, eye) || !ctx.facing(from, dir)) return;
            eye.y += EYE_HEIGHT;
            // Blocks: Stop ends the line at the first solid block, so nothing behind a wall is reached.
            if (blocksStop) length = (float) openLength(ctx.store.getExternalData().getWorld(), eye, dir, length);
            double half = length * 0.5;
            List<Ref<EntityStore>> found = SpatialResource.getThreadLocalReferenceList();
            ctx.store.getResource(CollisionModule.get().getTangibleEntitySpatialResourceType()).getSpatialStructure()
                .collect(new Vector3d(eye.x + dir.x * half, eye.y + dir.y * half, eye.z + dir.z * half), half + 2.0, found);
            double reach = rayWidth.eval(ctx) + BODY_RADIUS;
            int n = 0;
            @SuppressWarnings("unchecked")
            Ref<EntityStore>[] hits = new Ref[found.size()];
            double[] along = new double[found.size()];
            for (int i = 0; i < found.size(); i++)
            {
                Ref<EntityStore> ref = found.get(i);
                if (ref == null || !ref.isValid() || OwnedRoster.same(ref, from) || !ctx.position(ref, at)) continue;
                at.y += BODY_HEIGHT;
                double dx = at.x - eye.x, dy = at.y - eye.y, dz = at.z - eye.z;
                double t = dx * dir.x + dy * dir.y + dz * dir.z;
                if (t < 0 || t > length + BODY_RADIUS) continue;
                double px = dx - dir.x * t, py = dy - dir.y * t, pz = dz - dir.z * t;
                if (px * px + py * py + pz * pz > reach * reach) continue;
                int j = n++;
                while (j > 0 && along[j - 1] > t)
                {
                    hits[j] = hits[j - 1];
                    along[j] = along[j - 1];
                    j--;
                }
                hits[j] = ref;
                along[j] = t;
            }
            for (int i = 0; i < n; i++) ctx.addTarget(hits[i]);
        }

        /** A standing body's middle above its feet, its rough radius, and where eyes sit. */
        private static final double BODY_HEIGHT = 0.9, BODY_RADIUS = 0.4, EYE_HEIGHT = 1.6;

        private void sortNearest(EffectContext ctx)
        {
            int n = ctx.targetCount();
            if (n < 2) return;
            Vector3d c = CENTER.get();
            if (!ctx.position(ctx.subject(center), c)) return;
            Vector3d at = AT.get();
            // Insertion sort: target counts are small and this allocates nothing.
            @SuppressWarnings("unchecked")
            Ref<EntityStore>[] refs = new Ref[n];
            double[] d = new double[n];
            for (int i = 0; i < n; i++)
            {
                refs[i] = ctx.targetAt(i);
                d[i] = ctx.position(refs[i], at) ? at.distanceSquared(c) : Double.MAX_VALUE;
            }
            for (int i = 1; i < n; i++)
            {
                Ref<EntityStore> r = refs[i];
                double k = d[i];
                int j = i - 1;
                while (j >= 0 && d[j] > k)
                {
                    refs[j + 1] = refs[j];
                    d[j + 1] = d[j];
                    j--;
                }
                refs[j + 1] = r;
                d[j + 1] = k;
            }
            ctx.clearTargets();
            for (Ref<EntityStore> r : refs) ctx.addTarget(r);
        }

        private void shuffle(EffectContext ctx)
        {
            int n = ctx.targetCount();
            @SuppressWarnings("unchecked")
            Ref<EntityStore>[] refs = new Ref[n];
            for (int i = 0; i < n; i++) refs[i] = ctx.targetAt(i);
            for (int i = n - 1; i > 0; i--)
            {
                int j = (int) (ctx.random() * (i + 1));
                Ref<EntityStore> t = refs[i];
                refs[i] = refs[j];
                refs[j] = t;
            }
            ctx.clearTargets();
            for (Ref<EntityStore> r : refs) ctx.addTarget(r);
        }
    }
}
