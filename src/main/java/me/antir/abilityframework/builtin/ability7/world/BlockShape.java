package me.antir.abilityframework.builtin.ability7.world;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.Formula;
import me.antir.abilityframework.builtin.ability7.expr.Symbol;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import org.joml.Vector3d;

import javax.annotation.Nullable;

/**
 * The volume a block op works on, placed at a subject in a frame that follows its heading (an owned
 * entity's travel direction, else the look). One key names the figure:
 *
 * <pre>
 * { "Sphere": 3 }                                            // ball; "Inner": 2 hollows it
 * { "Box": { "Width": 3, "Height": 2, "Length": 5 } }        // centred on the anchor
 * { "Blade": { "Length": 3, "Width": 1.5 }, "Roll": "Roll" } // a thin cut reaching Length ahead
 * { "Cylinder": { "Radius": 2, "Height": 12, "Depth": 2 } }  // upright, Height up and Depth down
 * { "Lattice": { "Radius": 8, "Spacing": 4, "Spherical": true } }   // dices into cubes
 * { "Lattice": { "Radius": 6, "Spacing": 4, "Align": "Cell" } }      // the anchor in the middle of a cell
 * { "Web": { "Radius": 9, "Spacing": 3, "Spokes": 10, "Inner": 1.5, "Thickness": 0.45 }, "Facing": "World" }
 * </pre>
 *
 * Shared keys: {@code At} (Self, Owner, Caster, Target, or Block: the {@code AimBlock} cursor's cell, framed by the look), {@code Forward}/{@code Up}/{@code Right}
 * offsets along the frame, {@code Roll} (degrees about the heading), {@code Facing}
 * ({@code Heading} default, {@code Flat} = yaw only, {@code World} = axis aligned), {@code Trail}
 * (seconds; read by {@code BreakBlocks} only, see {@link Placed#forEachAlong}). Every number is a
 * formula. A figure thinner than a block is widened to stay watertight at any angle.
 */
public final class BlockShape
{
    /** Half-extent cap per axis, so a mis-stamped radius cannot walk millions of blocks. */
    public static final int MAX_REACH = 96;

    public static final int SPHERE = 0, BOX = 1, BLADE = 2, CYLINDER = 3, LATTICE = 4, WEB = 5;
    public static final int FACE_HEADING = 0, FACE_FLAT = 1, FACE_WORLD = 2;
    /** Lattice grids: through the anchor; shifted half a spacing (anchor mid-cell); on the world's own grid. */
    public static final int ALIGN_ANCHOR = 0, ALIGN_CELL = 1, ALIGN_WORLD = 2;

    /** Web defaults, gen-4's: eight spokes, strands just under half a block (one block wide). */
    private static final float WEB_SPOKES = 8f, WEB_STRAND = 0.45f;

    /** Trail restamps travel at most this far between runs; past it the entity teleported, not flew. */
    private static final double MAX_TRAIL = 128.0;

    // ======================== AUTHORING ========================
    public static final class BoxSpec
    {
        public static final BuilderCodec<BoxSpec> CODEC = BuilderCodec.builder(BoxSpec.class, BoxSpec::new)
            .append(new KeyedCodec<>("Width", Formula.CODEC), (s, v) -> s.width = v, s -> s.width).add()
            .append(new KeyedCodec<>("Height", Formula.CODEC), (s, v) -> s.height = v, s -> s.height).add()
            .append(new KeyedCodec<>("Length", Formula.CODEC), (s, v) -> s.length = v, s -> s.length).add()
            .append(new KeyedCodec<>("Thickness", Formula.CODEC), (s, v) -> s.height = v, s -> s.height).add()
            .build();

        Formula width, height, length;
    }

    public static final class CylinderSpec
    {
        public static final BuilderCodec<CylinderSpec> CODEC = BuilderCodec.builder(CylinderSpec.class, CylinderSpec::new)
            .append(new KeyedCodec<>("Radius", Formula.CODEC), (s, v) -> s.radius = v, s -> s.radius).add()
            .append(new KeyedCodec<>("Height", Formula.CODEC), (s, v) -> s.height = v, s -> s.height).add()
            .append(new KeyedCodec<>("Depth", Formula.CODEC), (s, v) -> s.depth = v, s -> s.depth).add()
            .build();

        Formula radius, height, depth;
    }

    public static final class LatticeSpec
    {
        public static final BuilderCodec<LatticeSpec> CODEC = BuilderCodec.builder(LatticeSpec.class, LatticeSpec::new)
            .append(new KeyedCodec<>("Radius", Formula.CODEC), (s, v) -> s.radius = v, s -> s.radius).add()
            .append(new KeyedCodec<>("Spacing", Formula.CODEC), (s, v) -> s.spacing = v, s -> s.spacing).add()
            .append(new KeyedCodec<>("Depth", Formula.CODEC), (s, v) -> s.depth = v, s -> s.depth).add()
            .append(new KeyedCodec<>("Core", Formula.CODEC), (s, v) -> s.core = v, s -> s.core).add()
            .append(new KeyedCodec<>("Spherical", Codec.BOOLEAN), (s, v) -> s.spherical = v, s -> s.spherical).add()
            .append(new KeyedCodec<>("EdgesOnly", Codec.BOOLEAN), (s, v) -> s.edgesOnly = v, s -> s.edgesOnly).add()
            .append(new KeyedCodec<>("Align", Codec.STRING), (s, v) -> s.align = v, s -> s.align).add()
            .build();

        Formula radius, spacing, depth, core;
        boolean spherical, edgesOnly;
        String align;
    }

    /**
     * gen-4's radial web, laid in the frame's right/forward plane (horizontal under {@code Facing} Flat or
     * World; {@code World} also reproduces gen-4's spoke angles exactly): a solid hub {@code Inner}
     * (default half the spacing), a ring every {@code Spacing}, {@code Spokes} radial lines, strands
     * {@code Thickness} HALF-wide (0.45 = one block), one block thin unless {@code Height} (half-extent)
     * is given.
     */
    public static final class WebSpec
    {
        public static final BuilderCodec<WebSpec> CODEC = BuilderCodec.builder(WebSpec.class, WebSpec::new)
            .append(new KeyedCodec<>("Radius", Formula.CODEC), (s, v) -> s.radius = v, s -> s.radius).add()
            .append(new KeyedCodec<>("Spacing", Formula.CODEC), (s, v) -> s.spacing = v, s -> s.spacing).add()
            .append(new KeyedCodec<>("Spokes", Formula.CODEC), (s, v) -> s.spokes = v, s -> s.spokes).add()
            .append(new KeyedCodec<>("Inner", Formula.CODEC), (s, v) -> s.inner = v, s -> s.inner).add()
            .append(new KeyedCodec<>("Thickness", Formula.CODEC), (s, v) -> s.thickness = v, s -> s.thickness).add()
            .append(new KeyedCodec<>("Height", Formula.CODEC), (s, v) -> s.height = v, s -> s.height).add()
            .build();

        Formula radius, spacing, spokes, inner, thickness, height;
    }

    public static final class Spec
    {
        public static final BuilderCodec<Spec> CODEC = BuilderCodec.builder(Spec.class, Spec::new)
            .append(new KeyedCodec<>("Sphere", Formula.CODEC), (s, v) -> s.sphere = v, s -> s.sphere).add()
            .append(new KeyedCodec<>("Inner", Formula.CODEC), (s, v) -> s.inner = v, s -> s.inner).add()
            .append(new KeyedCodec<>("Box", BoxSpec.CODEC), (s, v) -> s.box = v, s -> s.box).add()
            .append(new KeyedCodec<>("Blade", BoxSpec.CODEC), (s, v) -> s.blade = v, s -> s.blade).add()
            .append(new KeyedCodec<>("Cylinder", CylinderSpec.CODEC), (s, v) -> s.cylinder = v, s -> s.cylinder).add()
            .append(new KeyedCodec<>("Lattice", LatticeSpec.CODEC), (s, v) -> s.lattice = v, s -> s.lattice).add()
            .append(new KeyedCodec<>("Web", WebSpec.CODEC), (s, v) -> s.web = v, s -> s.web).add()
            .append(new KeyedCodec<>("Trail", Formula.CODEC), (s, v) -> s.trail = v, s -> s.trail).add()
            .append(new KeyedCodec<>("At", Codec.STRING), (s, v) -> s.at = v, s -> s.at).add()
            .append(new KeyedCodec<>("Forward", Formula.CODEC), (s, v) -> s.forward = v, s -> s.forward).add()
            .append(new KeyedCodec<>("Up", Formula.CODEC), (s, v) -> s.up = v, s -> s.up).add()
            .append(new KeyedCodec<>("Right", Formula.CODEC), (s, v) -> s.right = v, s -> s.right).add()
            .append(new KeyedCodec<>("Roll", Formula.CODEC), (s, v) -> s.roll = v, s -> s.roll).add()
            .append(new KeyedCodec<>("Facing", Codec.STRING), (s, v) -> s.facing = v, s -> s.facing).add()
            .build();

        Formula sphere, inner;
        BoxSpec box, blade;
        CylinderSpec cylinder;
        LatticeSpec lattice;
        WebSpec web;
        String at, facing;
        Formula forward, up, right, roll, trail;

        @Nullable
        public BlockShape link(Linker l)
        {
            int figures = (sphere != null ? 1 : 0) + (box != null ? 1 : 0) + (blade != null ? 1 : 0)
                + (cylinder != null ? 1 : 0) + (lattice != null ? 1 : 0) + (web != null ? 1 : 0);
            if (figures != 1)
            {
                l.error("a Shape names exactly one figure: Sphere, Box, Blade, Cylinder, Lattice or Web");
                return null;
            }
            int face = FACE_HEADING;
            if (facing != null)
            {
                switch (facing)
                {
                    case "Heading" -> face = FACE_HEADING;
                    case "Flat" -> face = FACE_FLAT;
                    case "World" -> face = FACE_WORLD;
                    default -> l.error("Facing is Heading, Flat or World");
                }
            }
            BlockShape s = new BlockShape();
            s.subject = "Block".equals(at) ? AT_BLOCK : subject(l, at);
            s.face = face;
            s.forward = l.expr(forward, Expr.ZERO);
            s.up = l.expr(up, Expr.ZERO);
            s.right = l.expr(right, Expr.ZERO);
            s.roll = l.expr(roll, Expr.ZERO);
            s.trail = l.optionalExpr(trail);
            if (sphere != null)
            {
                s.kind = SPHERE;
                s.a = l.expr(sphere);
                s.b = l.expr(inner, Expr.ZERO);
            }
            else if (box != null || blade != null)
            {
                BoxSpec b = box != null ? box : blade;
                s.kind = box != null ? BOX : BLADE;
                s.a = l.expr(b.width, Expr.ONE);
                s.b = l.expr(b.height, box != null ? Expr.ONE : Expr.ZERO);
                s.c = l.expr(b.length, Expr.ONE);
            }
            else if (cylinder != null)
            {
                s.kind = CYLINDER;
                s.a = l.expr(cylinder.radius, Expr.ONE);
                s.b = l.expr(cylinder.height, Expr.ONE);
                s.c = l.expr(cylinder.depth, Expr.ZERO);
            }
            else if (lattice != null)
            {
                s.kind = LATTICE;
                s.a = l.expr(lattice.radius, Expr.ONE);
                s.b = l.expr(lattice.spacing, Expr.of(4f));
                s.c = l.expr(lattice.depth, Expr.ZERO);
                s.d = l.expr(lattice.core, Expr.ZERO);
                s.spherical = lattice.spherical;
                s.edgesOnly = lattice.edgesOnly;
                if (lattice.align != null)
                {
                    switch (lattice.align)
                    {
                        case "Anchor" -> s.align = ALIGN_ANCHOR;
                        case "Cell" -> s.align = ALIGN_CELL;
                        case "World" -> s.align = ALIGN_WORLD;
                        default -> l.error("Align is Anchor, Cell or World");
                    }
                }
            }
            else
            {
                s.kind = WEB;
                s.a = l.expr(web.radius, Expr.ONE);
                s.b = l.expr(web.spacing, Expr.of(4f));
                s.c = l.expr(web.inner, Expr.ZERO);
                s.d = l.expr(web.thickness, Expr.of(WEB_STRAND));
                s.e = l.expr(web.height, Expr.ZERO);
                s.f = l.expr(web.spokes, Expr.of(WEB_SPOKES));
            }
            return s;
        }
    }

    /** Shape-only anchor: the block cursor ({@code AimBlock}). */
    private static final int AT_BLOCK = -2;

    /** A subject name (Self, Owner, Caster, Target) to its symbol; null is Self. */
    public static int subject(Linker l, @Nullable String name)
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

    // ======================== LINKED ========================
    int kind;
    int subject;
    int face;
    Expr a = Expr.ZERO, b = Expr.ZERO, c = Expr.ZERO, d = Expr.ZERO, e = Expr.ZERO, f = Expr.ZERO;
    Expr forward, up, right, roll;
    @Nullable
    Expr trail;
    boolean spherical, edgesOnly;
    int align;

    private BlockShape() {}

    /** Seconds of travel the figure is swept back along ({@code Trail} in the Shape), or null. */
    @Nullable
    public Expr trail() {
        return trail;
    }

    /**
     * A ball for ops whose figure is implied (an explosion, a dome), offset along the anchor's flat
     * heading.
     */
    public static BlockShape sphere(Expr radius, int subject, Expr forward, Expr up)
    {
        BlockShape s = new BlockShape();
        s.kind = SPHERE;
        s.subject = subject;
        s.face = FACE_FLAT;
        s.a = radius;
        s.forward = forward;
        s.up = up;
        s.right = Expr.ZERO;
        s.roll = Expr.ZERO;
        return s;
    }

    private static final ThreadLocal<Vector3d> AT = ThreadLocal.withInitial(Vector3d::new);
    private static final ThreadLocal<Vector3d> DIR = ThreadLocal.withInitial(Vector3d::new);

    /**
     * Evaluates the figure for this run into {@code out}.
     *
     * @return false when the anchor has no position
     */
    public boolean place(EffectContext ctx, Placed out)
    {
        Vector3d at = AT.get();
        Vector3d dir = DIR.get();
        boolean aimed;
        if (subject == AT_BLOCK)
        {
            // The cell the cursor names, as the Block anchor places it (the middle of its floor), framed by the look.
            if (!ctx.hasBlock) return false;
            at.set(ctx.blockX + 0.5, ctx.blockY, ctx.blockZ + 0.5);
            aimed = face != FACE_WORLD && ctx.heading(dir);
        }
        else
        {
            Ref<EntityStore> anchor = ctx.subject(subject);
            if (!ctx.position(anchor, at)) return false;
            aimed = face != FACE_WORLD && (subject == Symbol.S_SELF ? ctx.heading(dir) : ctx.facing(anchor, dir));
        }
        if (!aimed) dir.set(0, 0, 1);
        out.frame(at.x, at.y, at.z, dir.x, dir.y, dir.z, face == FACE_FLAT, roll.eval(ctx));
        out.shift(forward.eval(ctx), up.eval(ctx), right.eval(ctx));
        out.figure(kind, a.eval(ctx), b.eval(ctx), c.eval(ctx), d.eval(ctx), e.eval(ctx), f.eval(ctx), spherical, edgesOnly, align);
        return true;
    }

    private static final ThreadLocal<Placed> STAMP = ThreadLocal.withInitial(Placed::new);

    // ======================== PLACED ========================
    /** One evaluated figure in world space; reused, never shared across threads. */
    public static final class Placed
    {
        /** Anchor (and distance origin). */
        public double cx, cy, cz;
        public double fx, fy, fz, rx, ry, rz, ux, uy, uz;
        int kind;
        double a, b, c, d, e, f;
        boolean spherical, edgesOnly;
        int align;
        // Oriented box: local centre on the forward axis, half extents.
        double oz, hw, hh, hl;

        /** Sets the anchor and an orthonormal frame around a heading. */
        public void frame(double x, double y, double z, double hx, double hy, double hz, boolean flat, float rollDegrees)
        {
            cx = x;
            cy = y;
            cz = z;
            if (flat) hy = 0;
            double len = Math.sqrt(hx * hx + hy * hy + hz * hz);
            if (len < 1e-6)
            {
                hx = 0;
                hy = 0;
                hz = 1;
                len = 1;
            }
            fx = hx / len;
            fy = hy / len;
            fz = hz / len;
            // Right of a horizontal heading (x, z) is (-z, x); straight up or down borrows +x.
            double rl = Math.sqrt(fz * fz + fx * fx);
            if (rl < 1e-4)
            {
                rx = 1;
                ry = 0;
                rz = 0;
            }
            else
            {
                rx = -fz / rl;
                ry = 0;
                rz = fx / rl;
            }
            // up = right x forward
            ux = ry * fz - rz * fy;
            uy = rz * fx - rx * fz;
            uz = rx * fy - ry * fx;
            if (rollDegrees != 0f)
            {
                double t = Math.toRadians(rollDegrees), cos = Math.cos(t), sin = Math.sin(t);
                double nrx = rx * cos + ux * sin, nry = ry * cos + uy * sin, nrz = rz * cos + uz * sin;
                double nux = ux * cos - rx * sin, nuy = uy * cos - ry * sin, nuz = uz * cos - rz * sin;
                rx = nrx;
                ry = nry;
                rz = nrz;
                ux = nux;
                uy = nuy;
                uz = nuz;
            }
        }

        /** Moves the anchor along the frame. */
        public void shift(double forward, double up, double right)
        {
            if (forward == 0 && up == 0 && right == 0) return;
            // Up is world up, so a "1.5 up" offset means the same thing however the figure is rolled.
            double hx = fx, hz = fz, hl = Math.sqrt(hx * hx + hz * hz);
            if (hl > 1e-4)
            {
                hx /= hl;
                hz /= hl;
            }
            cx += fx * forward - hz * right;
            cy += fy * forward + up;
            cz += fz * forward + hx * right;
        }

        public void figure(int kind, double a, double b, double c, double d, boolean spherical, boolean edgesOnly) {
            figure(kind, a, b, c, d, 0, 0, spherical, edgesOnly, ALIGN_ANCHOR);
        }

        /** @param e web height; {@code f} web spokes; {@code align} a lattice's grid ({@link #ALIGN_ANCHOR}...) */
        public void figure(int kind, double a, double b, double c, double d, double e, double f, boolean spherical, boolean edgesOnly,
                           int align)
        {
            this.kind = kind;
            this.a = Math.max(0, a);
            this.b = Math.max(0, b);
            this.c = Math.max(0, c);
            this.d = Math.max(0, d);
            this.e = Math.max(0, e);
            this.f = Math.max(0, f);
            this.spherical = spherical;
            this.edgesOnly = edgesOnly;
            this.align = align;
            switch (kind)
            {
                case BOX ->
                {
                    oz = 0;
                    hw = this.a * 0.5;
                    hh = this.b * 0.5;
                    hl = this.c * 0.5;
                }
                case BLADE ->
                {
                    oz = this.c * 0.5;
                    hw = this.a * 0.5;
                    hh = this.b * 0.5;
                    hl = this.c * 0.5;
                }
                case LATTICE ->
                {
                    // Planar mode: a slab Depth thick across the heading.
                    oz = 0;
                    hw = this.a;
                    hh = this.a;
                    hl = this.c > 0 ? this.c * 0.5 : this.a;
                }
                case WEB ->
                {
                    // A disc in the right/forward plane, Height (half) thick along up.
                    oz = 0;
                    hw = this.a;
                    hh = this.e;
                    hl = this.a;
                }
                default -> oz = hw = hh = hl = 0;
            }
            if (kind == WEB) hh = Math.max(hh, 0.5 * (Math.abs(ux) + Math.abs(uy) + Math.abs(uz)));
            if (kind == BOX || kind == BLADE)
            {
                // Watertight at any angle: a slab is at least half the L1 norm of its normal.
                hw = Math.max(hw, 0.5 * (Math.abs(rx) + Math.abs(ry) + Math.abs(rz)));
                hh = Math.max(hh, 0.5 * (Math.abs(ux) + Math.abs(uy) + Math.abs(uz)));
                hl = Math.max(hl, 0.5 * (Math.abs(fx) + Math.abs(fy) + Math.abs(fz)));
            }
        }

        /** The same figure as {@code src}, fitted to this frame (a scattered cut reuses one figure). */
        public void figureLike(Placed src) {
            figure(src.kind, src.a, src.b, src.c, src.d, src.e, src.f, src.spherical, src.edgesOnly, src.align);
        }

        /** {@code src} whole (frame and figure), with its anchor moved to {@code (x, y, z)}. */
        void copyAt(Placed src, double x, double y, double z)
        {
            cx = x;
            cy = y;
            cz = z;
            fx = src.fx;
            fy = src.fy;
            fz = src.fz;
            rx = src.rx;
            ry = src.ry;
            rz = src.rz;
            ux = src.ux;
            uy = src.uy;
            uz = src.uz;
            figureLike(src);
        }

        /** The ball around the anchor that holds the whole figure. */
        public double reach()
        {
            return Math.min(MAX_REACH, switch (kind)
            {
                case SPHERE -> a;
                case CYLINDER -> Math.sqrt(a * a + Math.max(b, c) * Math.max(b, c));
                case LATTICE -> spherical ? a : a * Math.sqrt(3);
                default -> Math.abs(oz) + Math.sqrt(hw * hw + hh * hh + hl * hl);
            });
        }

        /** Whether the world point (a block centre) is inside. */
        public boolean contains(double px, double py, double pz)
        {
            double dx = px - cx, dy = py - cy, dz = pz - cz;
            switch (kind)
            {
                case SPHERE:
                {
                    double d2 = dx * dx + dy * dy + dz * dz;
                    return d2 <= a * a && (b <= 0 || d2 >= b * b);
                }
                case CYLINDER:
                    return dx * dx + dz * dz <= a * a && dy <= b && dy >= -c;
                case LATTICE:
                    return lattice(px, py, pz, dx, dy, dz);
                case WEB:
                {
                    double ly = dx * ux + dy * uy + dz * uz;
                    if (Math.abs(ly) > hh) return false;
                    // Across the plane as (-right, forward): under Facing World that is exactly (east, south),
                    // gen-4's axes, so the spokes fall on the same angles.
                    double ox = -(dx * rx + dy * ry + dz * rz), oz = dx * fx + dy * fy + dz * fz;
                    if (ox * ox + oz * oz > a * a) return false;
                    int spacing = Math.max(2, (int) Math.round(b));
                    return onWeb(ox, oz, spacing, Math.max(1, (int) Math.round(f)), d, c > 0 ? c : spacing * 0.5);
                }
                default:
                {
                    double lx = dx * rx + dy * ry + dz * rz;
                    double ly = dx * ux + dy * uy + dz * uz;
                    double lz = dx * fx + dy * fy + dz * fz - oz;
                    return Math.abs(lx) <= hw && Math.abs(ly) <= hh && Math.abs(lz) <= hl;
                }
            }
        }

        private boolean lattice(double px, double py, double pz, double dx, double dy, double dz)
        {
            double r = a;
            int spacing = Math.max(2, (int) Math.round(b));
            if (c > 0)
            {
                // Planar: a slab across the heading, gridded on its face only. A tilted slab has no world
                // grid to sit on, so World reads as Anchor here.
                double lz = dx * fx + dy * fy + dz * fz;
                if (Math.abs(lz) > c * 0.5) return false;
                double lx = dx * rx + dy * ry + dz * rz, ly = dx * ux + dy * uy + dz * uz;
                if (spherical ? lx * lx + ly * ly > r * r : Math.abs(lx) > r || Math.abs(ly) > r) return false;
                int shift = align == ALIGN_CELL ? spacing / 2 : 0;
                int on = (onGrid(lx, spacing, shift) ? 1 : 0) + (onGrid(ly, spacing, shift) ? 1 : 0);
                return on >= 1;
            }
            double d2 = dx * dx + dy * dy + dz * dz;
            if (spherical ? d2 > r * r : Math.abs(dx) > r || Math.abs(dy) > r || Math.abs(dz) > r) return false;
            if (d > 0 && d2 <= d * d) return false;
            // A world-axis grid: removing the planes leaves free-standing cubes.
            int on = (onAxis(px, cx, spacing) ? 1 : 0) + (onAxis(py, cy, spacing) ? 1 : 0) + (onAxis(pz, cz, spacing) ? 1 : 0);
            return on >= (edgesOnly ? 2 : 1);
        }

        /**
         * One world axis of the volumetric grid. Anchor: planes through the anchor. Cell (gen-4's
         * {@code Align: Origin}): planes half a spacing either side of the anchor's block, so it stands in
         * the middle of a whole cell. World: the world's own grid, so two lattices cast anywhere interlock.
         */
        private boolean onAxis(double p, double anchor, int spacing)
        {
            return switch (align)
            {
                case ALIGN_WORLD -> Math.floorMod((int) Math.floor(p), spacing) == 0;
                case ALIGN_CELL -> Math.floorMod((int) Math.floor(p) - (int) Math.floor(anchor) + spacing / 2, spacing) == 0;
                default -> onGrid(p - anchor, spacing, 0);
            };
        }

        private static boolean onGrid(double offset, int spacing, int shift) {
            return Math.floorMod((int) Math.floor(offset + 0.5) + shift, spacing) == 0;
        }

        /**
         * gen-4's web test ({@code VolumeSource.onWeb}): the hub, a ring every {@code spacing}, or a spoke.
         * Spokes use perpendicular distance {@code r * sin(dTheta)} so strands keep constant width outward.
         */
        static boolean onWeb(double ox, double oz, int spacing, int spokes, double strand, double hub)
        {
            double r = Math.sqrt(ox * ox + oz * oz);
            if (r <= hub) return true;
            double ring = Math.round(r / spacing) * (double) spacing;
            if (ring > 0.0 && Math.abs(r - ring) <= strand) return true;
            double share = (Math.PI * 2.0) / spokes;
            double angle = Math.atan2(oz, ox);
            double past = angle - Math.floor(angle / share) * share;
            return r * Math.sin(Math.min(past, share - past)) <= strand;
        }

        /** Squared distance from the anchor to a block centre. */
        public double distance2(int x, int y, int z)
        {
            double dx = x + 0.5 - cx, dy = y + 0.5 - cy, dz = z + 0.5 - cz;
            return dx * dx + dy * dy + dz * dz;
        }

        /** Calls {@code out} for every block whose centre is inside. */
        public void forEach(Visitor out)
        {
            int minX, maxX, minY, maxY, minZ, maxZ;
            if (kind == SPHERE || kind == CYLINDER || (kind == LATTICE && c <= 0))
            {
                double rx0 = kind == CYLINDER ? a : Math.min(MAX_REACH, a);
                double up = kind == CYLINDER ? b : rx0, down = kind == CYLINDER ? c : rx0;
                minX = (int) Math.floor(cx - rx0);
                maxX = (int) Math.floor(cx + rx0);
                minZ = (int) Math.floor(cz - rx0);
                maxZ = (int) Math.floor(cz + rx0);
                minY = (int) Math.floor(cy - Math.min(MAX_REACH, down));
                maxY = (int) Math.floor(cy + Math.min(MAX_REACH, up));
            }
            else
            {
                // The oriented box's world extents, per axis.
                double ocx = cx + fx * oz, ocy = cy + fy * oz, ocz = cz + fz * oz;
                double ex = Math.min(MAX_REACH, Math.abs(rx) * hw + Math.abs(ux) * hh + Math.abs(fx) * hl);
                double ey = Math.min(MAX_REACH, Math.abs(ry) * hw + Math.abs(uy) * hh + Math.abs(fy) * hl);
                double ez = Math.min(MAX_REACH, Math.abs(rz) * hw + Math.abs(uz) * hh + Math.abs(fz) * hl);
                minX = (int) Math.floor(ocx - ex);
                maxX = (int) Math.floor(ocx + ex);
                minY = (int) Math.floor(ocy - ey);
                maxY = (int) Math.floor(ocy + ey);
                minZ = (int) Math.floor(ocz - ez);
                maxZ = (int) Math.floor(ocz + ez);
            }
            for (int x = minX; x <= maxX; x++)
            {
                for (int z = minZ; z <= maxZ; z++)
                {
                    for (int y = minY; y <= maxY; y++)
                    {
                        if (contains(x + 0.5, y + 0.5, z + 0.5)) out.accept(x, y, z);
                    }
                }
            }
        }

        /**
         * Calls {@code out} for every block the figure sweeps travelling from {@code (x0, y0, z0)} to its
         * anchor: gen-4's Volume {@code Trail}, so a fast or swung carve stamped once per beat leaves a
         * continuous tunnel instead of a string of beads. A solid sphere is the exact capsule; any other
         * figure is restamped along the segment every half block (or less, for one thinner than that).
         * A jump past {@link #MAX_TRAIL} is a teleport, not travel: the plain figure.
         */
        public void forEachAlong(double x0, double y0, double z0, Visitor out)
        {
            double sx = cx - x0, sy = cy - y0, sz = cz - z0;
            double length2 = sx * sx + sy * sy + sz * sz;
            if (length2 < 1e-4 || length2 > MAX_TRAIL * MAX_TRAIL)
            {
                forEach(out);
                return;
            }
            if (kind == SPHERE && b <= 0)
            {
                double r = Math.min(MAX_REACH, a);
                int minX = (int) Math.floor(Math.min(x0, cx) - r), maxX = (int) Math.floor(Math.max(x0, cx) + r);
                int minY = (int) Math.floor(Math.min(y0, cy) - r), maxY = (int) Math.floor(Math.max(y0, cy) + r);
                int minZ = (int) Math.floor(Math.min(z0, cz) - r), maxZ = (int) Math.floor(Math.max(z0, cz) + r);
                double r2 = r * r;
                for (int x = minX; x <= maxX; x++)
                {
                    for (int z = minZ; z <= maxZ; z++)
                    {
                        for (int y = minY; y <= maxY; y++)
                        {
                            double px = x + 0.5 - x0, py = y + 0.5 - y0, pz = z + 0.5 - z0;
                            double t = Math.max(0.0, Math.min(1.0, (px * sx + py * sy + pz * sz) / length2));
                            px -= sx * t;
                            py -= sy * t;
                            pz -= sz * t;
                            if (px * px + py * py + pz * pz <= r2) out.accept(x, y, z);
                        }
                    }
                }
                return;
            }
            double length = Math.sqrt(length2);
            double step = Math.max(0.25, Math.min(0.5, Math.min(hw > 0 ? hw : 0.5, Math.min(hh > 0 ? hh : 0.5, hl > 0 ? hl : 0.5))));
            int stamps = (int) Math.ceil(length / step);
            Placed stamp = STAMP.get();
            for (int i = 0; i < stamps; i++)
            {
                double t = (double) i / stamps;
                stamp.copyAt(this, x0 + sx * t, y0 + sy * t, z0 + sz * t);
                stamp.forEach(out);
            }
            forEach(out);
        }
    }

    @FunctionalInterface
    public interface Visitor
    {
        void accept(int x, int y, int z);
    }
}
