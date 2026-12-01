package me.antir.abilityframework.builtin.ability.data.query.sources;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructMotion;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.query.IQuerySource;
import me.antir.abilityframework.builtin.ability.data.query.QueryCollector;
import me.antir.abilityframework.builtin.ability.data.query.QueryDebug;
import me.antir.abilityframework.builtin.ability.data.query.QueryKind;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.constructEntity.Placement;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;
import org.joml.Vector3d;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Block positions (and bodies) in a shape, for carves, digs and shaped charges.
 *
 * <pre>
 * { "Volume": { "Shape": "Sphere",  "Radius": 6 } }
 * { "Volume": { "Shape": "Box",     "Radius": 4, "Height": 2 } }
 * { "Volume": { "Shape": "Cylinder", "Radius": 3, "Height": 12, "Offset": { "Up": 10.5 } } }
 * { "Volume": { "Shape": "Line",    "Length": 20, "Thickness": 1 } }
 * { "Volume": { "Shape": "Blade",   "Length": 8, "Width": 1.5, "Height": 0 } }
 * { "Volume": { "Shape": "Lattice", "Radius": "12 + 6 * $Charge", "Spacing": 4, "Inner": 2,
 *               "Spherical": true } }
 * { "Volume": { "Shape": "Lattice", "Radius": 6, "Spacing": 4, "Align": "Origin" } }
 * { "Volume": { "Shape": "Box",     "Radius": 3, "Height": 12, "Offset": { "Up": 10.5 } } }
 * { "Volume": { "Shape": "Web",     "Radius": 9, "Spacing": 3, "Spokes": 10, "Inner": 1.5,
 *               "Thickness": 0.45, "Offset": { "Up": -1 } } }
 * { "Volume": { "Shape": "Sphere",  "Radius": 4, "Trail": 0.15 } }   // a flying bore, seamless
 * </pre>
 *
 * <p>Its own source (not an option on {@code Sphere}) because block volumes cost thousands of positions.
 *
 * <ul>
 * <li>Shapes are world-aligned (so overlapping carves interlock; a cylinder's axis is world up) except
 *     {@code Line}, which follows the aim, and {@code Blade}, the one shape that reads the sweeper's
 *     full rotation including roll.</li>
 * <li>{@code Cylinder}: round footprint, flat ends (a tall {@code Sphere} tapers; a {@code Box} has
 *     corners). Same cost as the sphere walk.</li>
 * <li>{@code Web}: rings ({@code Spacing}) and {@code Spokes} about the centre, strands
 *     {@code Thickness} half-wide, solid hub {@code Inner}. A one-block sheet unless {@code Height} is
 *     given. See {@link #onWeb}.</li>
 * <li>{@code Lattice}: planes every {@code Spacing}; {@code "Align": "Origin"} centres the sweeper in a
 *     whole cell (see {@link #onLattice}).</li>
 * <li>{@code At} ({@link SweepOrigin}) picks whose position the shape is built around; {@code Offset}
 *     ({@code Forward}/{@code Up}/{@code Right}/{@code Flat}, via {@link Placement#shift}) then moves
 *     the centre only, e.g. to stand a column on its impact. The collector's origin is the shifted
 *     point.</li>
 * <li>{@code Trail} (Sphere only): seconds of the sweeper's own path (the per-tick history
 *     {@link ConstructMotion} keeps) the block walk also covers, a tube along it. A moving carve
 *     stamped once per beat otherwise leaves a sphere per beat: a bore pinched between stamps, with a
 *     one-block notch at each stamp's poles. Set it to the beat's interval or a little over. Still,
 *     or not a construct, it is the plain sphere; bodies are tested against the sphere.</li>
 * <li>Entities in the same shape from one sweep: box-against-box in the blade's frame for oriented
 *     shapes, nearest box point for round ones. Thin axes are padded by {@link #THIN_PAD} since the walk
 *     carves whole blocks.</li>
 * <li>Emits positions one at a time in scan order without collecting, so a {@code Limit} stops the walk;
 *     chunk grouping is the writer's job ({@code BreakBlock}).</li>
 * </ul>
 */
public final class VolumeSource implements IQuerySource
{
    private static final int SPHERE = 0;
    private static final int BOX = 1;
    private static final int LINE = 2;
    private static final int LATTICE = 3;
    private static final int BLADE = 4;
    private static final int CYLINDER = 5;
    private static final int WEB = 6;

    /**
     * Oriented walk step: a third of a block so diagonals do not skip blocks. Repeated positions are
     * cheaper than deduplicating.
     */
    private static final double STEP = 1.0 / 3.0;

    /** Entity-side padding on a shape's thin axis: the walk removes whole blocks, not a plane. */
    private static final double THIN_PAD = 0.5;

    /** Broad-phase slack so a body whose origin is outside but box is inside is gathered. */
    private static final double BOUNDS_SLACK = 3.0;

    /** Guards the degenerate-axis cases in the box-against-box test. */
    private static final double SAT_EPSILON = 1.0e-9;

    private static final int DEFAULT_SPOKES = 8;

    /** Strand half-width default: just under half a block, so a strand is one block wide. */
    private static final double DEFAULT_STRAND = 0.45;

    private final int shape;

    private final Value radius;
    /** Vertical half-extent; falls back to the radius (zero for a web). */
    @Nullable
    private final Value height;

    /** Line and blade: reach ahead of the sweeper. */
    @Nullable
    private final Value length;
    /** Line: cut thickness. Web: strand half-width. */
    @Nullable
    private final Value thickness;

    /** Blade only: half-width across the cut, along the blade's rolled right. */
    @Nullable
    private final Value width;

    /** Lattice: blocks between planes. Web: blocks between rings. */
    private final int spacing;
    @Nullable
    private final Value inner;
    private final boolean spherical;

    /** Web only; compile-time so the weave stays the same at every level (only the radius scales). */
    private final int spokes;

    /**
     * Lattice only: planes from the sweep's own block rather than the world grid, leaving the sweeper in
     * the middle of a whole cell. World alignment (default) lets overlapping grids interlock.
     */
    private final boolean alignToOrigin;

    /** Default false: constructs have hitboxes, so a slash would otherwise hit itself first. */
    private final boolean includeCaster;

    /** Centre shift in the sweeper's frame; null per unshifted axis. */
    @Nullable
    private final Value offsetForward;
    @Nullable
    private final Value offsetUp;
    @Nullable
    private final Value offsetRight;

    private final boolean offsetFlat;

    /** A {@link SweepOrigin} code, applied before the offset. */
    private final int at;

    /** Sphere only: seconds of the sweeper's travel the walk reaches back along; null for none. */
    @Nullable
    private final Value trail;

    public VolumeSource(int shape, Value radius, @Nullable Value height, @Nullable Value length,
                        @Nullable Value thickness, @Nullable Value width, int spacing,
                        @Nullable Value inner, boolean spherical, boolean includeCaster,
                        boolean alignToOrigin, @Nullable Value offsetForward, @Nullable Value offsetUp,
                        @Nullable Value offsetRight, boolean offsetFlat, int at, int spokes,
                        @Nullable Value trail)
    {
        this.trail = trail;
        this.spokes = spokes;
        this.at = at;
        this.offsetForward = offsetForward;
        this.offsetUp = offsetUp;
        this.offsetRight = offsetRight;
        this.offsetFlat = offsetFlat;
        this.alignToOrigin = alignToOrigin;
        this.includeCaster = includeCaster;
        this.shape = shape;
        this.radius = radius;
        this.height = height;
        this.length = length;
        this.thickness = thickness;
        this.width = width;
        this.spacing = spacing;
        this.inner = inner;
        this.spherical = spherical;
    }

    // ======================== AUTHORING ========================
    @Nullable
    public static IQuerySource compile(@Nullable BsonValue body, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String named = Bson.str(config, "Shape", "Sphere");

        int shape = switch (named == null ? "Sphere" : named)
        {
            case "Sphere" -> SPHERE;
            case "Box" -> BOX;
            case "Cylinder", "Column", "Pillar" -> CYLINDER;
            case "Line" -> LINE;
            case "Blade", "Slash" -> BLADE;
            case "Lattice", "Grid" -> LATTICE;
            case "Web", "Cobweb" -> WEB;
            default -> -1;
        };
        if (shape < 0)
        {
            out.error("Shape", "'" + named + "' is not a volume; write Sphere, Box, Cylinder, Line,"
                + " Blade, Lattice or Web");
            return null;
        }

        // Line and blade use Length; everything else needs a Radius.
        if (shape != LINE && shape != BLADE && !Bson.has(config, "Radius"))
        {
            out.error("Radius", "a volume needs a radius to sweep");
            return null;
        }

        int spacing = Math.max(1, Bson.i(config, "Spacing", 4));
        if (shape == LATTICE && spacing < 2)
        {
            out.error("Spacing", "a lattice with a spacing below 2 is a solid sphere; use a Sphere");
        }
        if (shape == WEB && spacing < 2)
        {
            out.error("Spacing", "a web with a ring spacing below 2 has no gaps between its rings;"
                + " it is a disc, so use a Cylinder");
        }

        // Explicit error: Spokes elsewhere means someone wanted a web and got a working grid.
        int spokes = Math.max(2, Bson.i(config, "Spokes", DEFAULT_SPOKES));
        if (Bson.has(config, "Spokes") && shape != WEB)
        {
            out.error("Spokes", "only a web has spokes; every other volume is filled or planar");
        }

        String aligned = Bson.str(config, "Align", "World");
        boolean alignToOrigin = "Origin".equals(aligned) || "Centre".equals(aligned) || "Center".equals(aligned);
        if (!alignToOrigin && !"World".equals(aligned))
        {
            out.error("Align", "'" + aligned + "' is not an alignment — write World (the default, so"
                + " two overlapping carves interlock) or Origin to put the sweeper in the middle of a"
                + " whole cell");
        }
        if (alignToOrigin && shape != LATTICE)
        {
            out.error("Align", "only a lattice has planes to align; every other volume is already"
                + " measured from the sweep's own centre");
        }

        if (Bson.has(config, "Trail") && (shape != SPHERE || !Bson.bool(config, "Spherical", true)))
        {
            out.error("Trail", "only a Sphere reaches back along its travel; the other shapes are"
                + " measured where they stand");
        }

        // On a line or blade the offset moves the start point.
        BsonDocument offset = Bson.doc(config, "Offset");

        return new VolumeSource(shape,
            out.value(Bson.get(config, "Radius"), "Volume.Radius", 0.0f),
            Bson.has(config, "Height") ? out.value(Bson.get(config, "Height"), "Volume.Height", 0.0f) : null,
            Bson.has(config, "Length") ? out.value(Bson.get(config, "Length"), "Volume.Length", 8.0f) : null,
            Bson.has(config, "Thickness") ? out.value(Bson.get(config, "Thickness"), "Volume.Thickness", 0.0f) : null,
            Bson.has(config, "Width") ? out.value(Bson.get(config, "Width"), "Volume.Width", 0.0f) : null,
            spacing,
            Bson.has(config, "Inner") ? out.value(Bson.get(config, "Inner"), "Volume.Inner", 0.0f) : null,
            Bson.bool(config, "Spherical", true),
            Bson.bool(config, "IncludeCaster", false),
            alignToOrigin,
            offset != null && Bson.has(offset, "Forward")
                ? out.value(Bson.get(offset, "Forward"), "Volume.Offset.Forward", 0.0f) : null,
            offset != null && Bson.has(offset, "Up")
                ? out.value(Bson.get(offset, "Up"), "Volume.Offset.Up", 0.0f) : null,
            offset != null && Bson.has(offset, "Right")
                ? out.value(Bson.get(offset, "Right"), "Volume.Offset.Right", 0.0f) : null,
            Bson.bool(offset, "Flat", false),
            SweepOrigin.compile(config, out),
            spokes,
            shape == SPHERE && Bson.has(config, "Trail")
                ? out.value(Bson.get(config, "Trail"), "Volume.Trail", 0.0f) : null);
    }

    @Override
    public int kinds() {
        return QueryKind.BLOCK.bit() | QueryKind.ENTITY.bit();
    }

    /**
     * Vertical half-extent: the authored {@code Height}, else the radius, else zero for a web (a sheet).
     * The single source for walk, body test and outline, so they cannot disagree.
     */
    private double heightOf(AbilityContext ctx, double radius)
    {
        if (this.height != null) return this.height.get(ctx);
        return this.shape == WEB ? 0.0 : radius;
    }

    /** Shifts the centre in the sweeper's frame via {@link Placement#shift} (shared with spawns). */
    private Vector3d offset(AbilityContext ctx, Vector3d centre)
    {
        if (this.offsetForward == null && this.offsetUp == null && this.offsetRight == null) return centre;

        Vector3d look = Aim.direction(ctx);
        if (this.offsetFlat) look = Placement.level(look);

        return Placement.shift(centre, look,
            this.offsetForward != null ? this.offsetForward.get(ctx) : 0.0,
            this.offsetUp != null ? this.offsetUp.get(ctx) : 0.0,
            this.offsetRight != null ? this.offsetRight.get(ctx) : 0.0);
    }

    /**
     * Draws the authored extents the body tests use (not the walk, which {@code ShowShape} already
     * shows). Heights are half extents throughout; the draw helpers convert.
     */
    @Override
    public void outline(AbilityContext ctx, QueryDebug draw)
    {
        Vector3d centre = SweepOrigin.of(ctx, this.at);
        if (centre == null) return;

        centre = offset(ctx, centre);

        if (this.shape == LINE || this.shape == BLADE)
        {
            outlineReach(ctx, draw, centre);
            return;
        }

        double radius = this.radius.get(ctx);
        if (radius < 0.0) return;
        double height = heightOf(ctx, radius);

        switch (this.shape)
        {
            case BOX -> draw.box(centre, radius, height, radius);
            // Web and lattice draw their whole solid, matching the body tests.
            case CYLINDER, WEB -> draw.cylinder(centre, radius, height);
            // Ball only while Spherical; otherwise inBall tests the enclosing box.
            default -> {
                if (this.spherical) draw.sphere(centre, radius, height, radius);
                else draw.box(centre, radius, height, radius);
            }
        }
    }

    private void outlineReach(AbilityContext ctx, QueryDebug draw, Vector3d centre)
    {
        double reach = this.length != null ? this.length.get(ctx) : 8.0;
        if (reach <= 0.0) return;

        if (this.shape == LINE)
        {
            Vector3d forward = Aim.direction(ctx);
            double thick = this.thickness != null ? Math.max(0.0, Math.floor(this.thickness.get(ctx))) : 0.0;
            if (forward != null) draw.ray(centre, forward, reach, thick * 2.0);
            return;
        }

        Vector3d forward = new Vector3d();
        Vector3d right = new Vector3d();
        Vector3d up = new Vector3d();
        if (!Aim.basis(ctx, forward, right, up)) return;

        double across = this.width != null ? Math.max(0.0, this.width.get(ctx)) : 0.0;
        double tall = this.height != null ? Math.max(0.0, this.height.get(ctx)) : 0.0;

        // Centred half the reach ahead, as inBlade does: a blade reaches forward only.
        Vector3d at = new Vector3d(forward).mul(reach * 0.5).add(centre);
        draw.orientedBox(at, right, up, forward, across, tall, reach * 0.5);
    }

    @Override
    public void collect(QueryCollector out)
    {
        AbilityContext ctx = out.context();
        Vector3d centre = SweepOrigin.of(ctx, this.at);
        if (centre == null) return;

        centre = offset(ctx, centre);

        // After the shift, so sight and ordering measure from where the sweep actually is.
        out.origin(centre.x, centre.y, centre.z);

        // Bodies first, so both halves see the terrain before the carve changes it.
        if (out.wants(QueryKind.ENTITY)) entities(out, ctx, centre);
        if (!out.wants(QueryKind.BLOCK)) return;

        if (this.shape == LINE)
        {
            line(out, ctx, centre);
            return;
        }
        if (this.shape == BLADE)
        {
            blade(out, ctx, centre);
            return;
        }

        double radius = this.radius.get(ctx);
        if (radius < 0.0) return;

        double height = heightOf(ctx, radius);

        // The shape's own radius for distance falloffs (not the farthest block found).
        out.range(Math.max(radius, height));

        Ball ball = new Ball();
        ball.cx = (int) Math.floor(centre.x);
        ball.cy = (int) Math.floor(centre.y);
        ball.cz = (int) Math.floor(centre.z);
        // Sub-block centre offset, so small spheres do not snap half a block off.
        ball.fx = centre.x - ball.cx;
        ball.fy = centre.y - ball.cy;
        ball.fz = centre.z - ball.cz;
        ball.radiusSq = radius * radius;

        double core = this.inner != null ? this.inner.get(ctx) : 0.0;
        ball.coreSq = core * core;
        ball.round = this.shape != BOX && this.shape != CYLINDER && this.shape != WEB && this.spherical;
        // Round across, square up: the ball's walk with the box's caps. A web is a thinned cylinder.
        ball.column = this.shape == CYLINDER || this.shape == WEB;
        ball.tall = height;

        if (this.shape == WEB)
        {
            // Unsquared half-width: rings compare against the nearest multiple of the spacing.
            ball.strand = this.thickness != null
                ? Math.max(0.0, this.thickness.get(ctx))
                : DEFAULT_STRAND;
            // Inner is the solid hub the spokes run out of.
            ball.hub = core > 0.0 ? core : this.spacing * 0.5;
        }

        if (ball.round && this.trail != null) behind(ctx, centre, ball, this.trail.get(ctx));

        int reach;
        int tall;
        if (ball.round || ball.column)
        {
            // +1: membership is per block centre and the sweep centre is off-lattice.
            reach = (int) Math.ceil(radius + ball.trailLength) + 1;
            tall = (int) Math.ceil(height + ball.trailLength) + 1;
        }
        else
        {
            // Whole blocks: Radius 4 is nine blocks across.
            reach = (int) Math.floor(radius);
            tall = (int) Math.floor(height);
            if (reach < 0) return;
        }

        // Centre-outward, one shell at a time: a budget-truncated sweep is then a smaller concentric
        // ball, where scan order would hand it the bottom layers.
        int outer = Math.max(reach, tall);
        for (int shell = 0; shell <= outer; shell++)
        {
            // Caps at dy = ±shell are new layers, filled solid.
            if (shell <= tall)
            {
                int span = Math.min(shell, reach);
                if (!square(out, ball, -shell, span)) return;
                if (shell != 0 && !square(out, ball, shell, span)) return;
            }

            // Layers between take only the new ring; past reach only caps remain.
            if (shell > reach) continue;
            int sides = Math.min(shell - 1, tall);
            for (int dy = -sides; dy <= sides; dy++)
            {
                if (!ring(out, ball, dy, shell)) return;
            }
        }
    }

    // ======================== BODIES ========================
    /** Every body standing in the shape: spatial-tree ball (outer reach plus slack), then a shape test per candidate. */
    private void entities(QueryCollector out, AbilityContext ctx, Vector3d centre)
    {
        Vector3d forward = null;
        Vector3d right = null;
        Vector3d up = null;

        double reach;
        double outer;
        double across = 0.0;
        double tall = 0.0;
        double radius = 0.0;
        double height = 0.0;

        if (this.shape == BLADE || this.shape == LINE)
        {
            reach = this.length != null ? this.length.get(ctx) : 8.0;
            if (reach <= 0.0) return;

            if (this.shape == BLADE)
            {
                forward = new Vector3d();
                right = new Vector3d();
                up = new Vector3d();
                if (!Aim.basis(ctx, forward, right, up)) return;

                across = this.width != null ? Math.max(0.0, this.width.get(ctx)) : 0.0;
                tall = this.height != null ? Math.max(0.0, this.height.get(ctx)) : 0.0;
            }
            else
            {
                forward = Aim.direction(ctx);
                if (forward == null) return;

                across = this.thickness != null ? Math.max(0.0, Math.floor(this.thickness.get(ctx))) : 0.0;
                tall = across;
            }

            // To the far corner, not just the reach.
            outer = Math.sqrt(reach * reach + across * across + tall * tall);
            out.range(outer);
        }
        else
        {
            radius = this.radius.get(ctx);
            if (radius < 0.0) return;
            height = heightOf(ctx, radius);
            reach = Math.max(radius, height);
            outer = reach;
            out.range(outer);
        }

        List<Ref<EntityStore>> found = ctx.cast().candidates();
        Aim.nearby(ctx, centre, outer + BOUNDS_SLACK, found);
        if (found.isEmpty()) return;

        Ref<EntityStore> caster = ctx.getCasterRef();
        Bounds bounds = new Bounds();

        for (int i = 0; i < found.size(); i++)
        {
            Ref<EntityStore> candidate = found.get(i);
            if (!this.includeCaster && caster != null && candidate.getIndex() == caster.getIndex()) continue;
            if (out.full(QueryKind.ENTITY)) return;
            if (!bounds.of(ctx.getStore(), candidate)) continue;

            boolean inside = switch (this.shape)
            {
                case BLADE -> inBlade(bounds, centre, forward, right, up, reach, across, tall);
                case LINE -> inLine(bounds, centre, forward, reach, across);
                // A web hits its whole disc (gaps are not dodges); only its thin height is.
                case CYLINDER, WEB -> inColumn(bounds, centre, radius, height);
                default -> inBall(bounds, centre, radius, height);
            };
            if (inside) out.offer(candidate);
        }
    }

    /** Sphere, box and lattice (whole ball, not just its planes: a cell is not a dodge). */
    private boolean inBall(Bounds bounds, Vector3d centre, double radius, double height)
    {
        double dx = bounds.clampX(centre.x) - centre.x;
        double dy = bounds.clampY(centre.y) - centre.y;
        double dz = bounds.clampZ(centre.z) - centre.z;

        double wide = radius + THIN_PAD;
        double high = height + THIN_PAD;
        if (Math.abs(dx) > wide || Math.abs(dz) > wide || Math.abs(dy) > high) return false;
        if (this.shape == BOX || !this.spherical) return true;

        // Ellipsoid, so Height means the same here as in the walk.
        double nx = dx / wide;
        double ny = high > 0.0 ? dy / high : 0.0;
        double nz = dz / wide;
        return nx * nx + ny * ny + nz * nz <= 1.0;
    }

    /** Nearest box point, horizontal distance plus vertical extent; both padded to match the block walk. */
    private boolean inColumn(Bounds bounds, Vector3d centre, double radius, double height)
    {
        double dy = bounds.clampY(centre.y) - centre.y;
        if (Math.abs(dy) > height + THIN_PAD) return false;

        double dx = bounds.clampX(centre.x) - centre.x;
        double dz = bounds.clampZ(centre.z) - centre.z;
        double wide = radius + THIN_PAD;
        return dx * dx + dz * dz <= wide * wide;
    }

    /** Sampled at the block walk's step, so body and block halves agree (including the square ends). */
    private boolean inLine(Bounds bounds, Vector3d from, Vector3d direction, double reach, double thick)
    {
        double slack = thick + THIN_PAD;
        double slackSq = slack * slack;

        for (double travelled = 0.0; travelled <= reach; travelled += STEP)
        {
            if (bounds.distanceSquaredTo(from.x + direction.x * travelled,
                from.y + direction.y * travelled,
                from.z + direction.z * travelled) <= slackSq) return true;
        }
        return false;
    }

    /**
     * Oriented blade box against the body's world box: full 15-axis separating-axis test. The nine
     * edge-cross axes matter for a thin box, where corner gaps are most near misses.
     */
    private boolean inBlade(Bounds bounds, Vector3d from, Vector3d forward, Vector3d right, Vector3d up,
                            double reach, double across, double tall)
    {
        // Centred half the reach ahead: a blade reaches forward only.
        double half = reach * 0.5;
        double cx = from.x + forward.x * half;
        double cy = from.y + forward.y * half;
        double cz = from.z + forward.z * half;

        double[] extent = { half, across + THIN_PAD, tall + THIN_PAD };
        double[][] axis = {
            { forward.x, forward.y, forward.z },
            { right.x, right.y, right.z },
            { up.x, up.y, up.z }
        };

        double[] other = { bounds.centreX() - cx, bounds.centreY() - cy, bounds.centreZ() - cz };
        double[] otherExtent = {
            (bounds.maxX - bounds.minX) * 0.5,
            (bounds.maxY - bounds.minY) * 0.5,
            (bounds.maxZ - bounds.minZ) * 0.5
        };

        // The body box is world-aligned, so the relative rotation is the blade's basis itself.
        double[][] abs = new double[3][3];
        double[] along = new double[3];
        for (int i = 0; i < 3; i++)
        {
            along[i] = axis[i][0] * other[0] + axis[i][1] * other[1] + axis[i][2] * other[2];
            for (int j = 0; j < 3; j++) abs[i][j] = Math.abs(axis[i][j]) + SAT_EPSILON;
        }

        // The blade's own three faces.
        for (int i = 0; i < 3; i++)
        {
            double spread = otherExtent[0] * abs[i][0] + otherExtent[1] * abs[i][1] + otherExtent[2] * abs[i][2];
            if (Math.abs(along[i]) > extent[i] + spread) return false;
        }

        // The world's three.
        for (int j = 0; j < 3; j++)
        {
            double spread = extent[0] * abs[0][j] + extent[1] * abs[1][j] + extent[2] * abs[2][j];
            if (Math.abs(other[j]) > otherExtent[j] + spread) return false;
        }

        // The nine edge-against-edge axes.
        for (int i = 0; i < 3; i++)
        {
            int i1 = (i + 1) % 3;
            int i2 = (i + 2) % 3;
            for (int j = 0; j < 3; j++)
            {
                int j1 = (j + 1) % 3;
                int j2 = (j + 2) % 3;

                double mine = extent[i1] * abs[i2][j] + extent[i2] * abs[i1][j];
                double theirs = otherExtent[j1] * abs[i][j2] + otherExtent[j2] * abs[i][j1];
                double gap = Math.abs(along[i2] * axis[i1][j] - along[i1] * axis[i2][j]);
                if (gap > mine + theirs) return false;
            }
        }
        return true;
    }

    /** Per-sweep walk parameters, allocated once per sweep (the walk itself allocates nothing). */
    private static final class Ball
    {
        int cx;
        int cy;
        int cz;
        /** Centre offset inside the centre block, in [0, 1). */
        double fx;
        double fy;
        double fz;
        double radiusSq;
        double coreSq;
        /** Vertical half-extent for flat-capped shapes. */
        double tall;
        /** Membership is a distance test (false for a box). */
        boolean round;
        /** Distance measured horizontally only (cylinder, web). */
        boolean column;
        /** Web: strand half-width. */
        double strand;
        /** Web: hub radius. */
        double hub;
        /**
         * Trail: the recorded path as offsets from the centre, x, y, z triples starting with the centre
         * itself; under two points is the plain ball.
         */
        double[] path;
        int points;
        /** Farthest path point from the centre, which widens the walk. */
        double trailLength;
    }

    /**
     * Lays the ball's trail along where the sweeper actually went ({@link ConstructMotion}'s per-tick
     * history), so a curved sweep carves its arc rather than a tangent line off it. Anything that is
     * not a moving construct keeps the plain ball.
     */
    private static void behind(AbilityContext ctx, Vector3d centre, Ball ball, double seconds)
    {
        if (seconds <= 0.0) return;

        Ref<EntityStore> self = ctx.getCasterRef();
        ConstructMotion motion = ctx.getComponent(self, ConstructMotion.getComponentType());
        TransformComponent transform = ctx.getComponent(self, TransformComponent.getComponentType());
        if (motion == null || transform == null) return;

        int ticks = Math.min(ConstructMotion.HISTORY, (int) Math.ceil(seconds * ctx.tps()));
        double[] recorded = new double[ticks * 3];
        int count = motion.recent(ticks, ctx.tick(), recorded);
        if (count == 0) return;

        // History is in body positions; the sweep centre may sit off the body (eye height, Offset).
        var body = transform.getPosition();
        double shiftX = centre.x - body.x;
        double shiftY = centre.y - body.y;
        double shiftZ = centre.z - body.z;

        double[] path = new double[(count + 1) * 3];
        int points = 1;
        double lastX = 0.0;
        double lastY = 0.0;
        double lastZ = 0.0;
        double farthestSq = 0.0;
        for (int i = 0; i < count; i++)
        {
            double x = recorded[i * 3] + shiftX - centre.x;
            double y = recorded[i * 3 + 1] + shiftY - centre.y;
            double z = recorded[i * 3 + 2] + shiftZ - centre.z;

            // Ticks that barely moved add segments and nothing else.
            double stepX = x - lastX;
            double stepY = y - lastY;
            double stepZ = z - lastZ;
            if (stepX * stepX + stepY * stepY + stepZ * stepZ < 0.0625) continue;

            path[points * 3] = x;
            path[points * 3 + 1] = y;
            path[points * 3 + 2] = z;
            points++;
            lastX = x;
            lastY = y;
            lastZ = z;
            farthestSq = Math.max(farthestSq, x * x + y * y + z * z);
        }
        if (points < 2) return;

        ball.path = path;
        ball.points = points;
        ball.trailLength = Math.sqrt(farthestSq);
    }

    /** Squared distance from an offset to the nearest point of the ball's trail path. */
    private static double toPath(Ball ball, double ox, double oy, double oz)
    {
        double[] path = ball.path;
        double best = Double.MAX_VALUE;
        for (int i = 0; i + 1 < ball.points; i++)
        {
            double ax = path[i * 3];
            double ay = path[i * 3 + 1];
            double az = path[i * 3 + 2];
            double sx = path[i * 3 + 3] - ax;
            double sy = path[i * 3 + 4] - ay;
            double sz = path[i * 3 + 5] - az;
            double px = ox - ax;
            double py = oy - ay;
            double pz = oz - az;

            double lengthSq = sx * sx + sy * sy + sz * sz;
            double along = lengthSq > 0.0 ? (px * sx + py * sy + pz * sz) / lengthSq : 0.0;
            along = Math.max(0.0, Math.min(1.0, along));
            px -= sx * along;
            py -= sy * along;
            pz -= sz * along;

            double d = px * px + py * py + pz * pz;
            if (d < best)
            {
                best = d;
                if (best <= ball.radiusSq) return best;
            }
        }
        return best;
    }
    /** A shell's cap layer, filled solid. */
    private boolean square(QueryCollector out, Ball ball, int dy, int span)
    {
        for (int dx = -span; dx <= span; dx++)
        {
            for (int dz = -span; dz <= span; dz++)
            {
                if (!position(out, ball, dx, dy, dz)) return false;
            }
        }
        return true;
    }

    /** The square annulus at Chebyshev radius {@code shell}, walked as four edges so the total stays one cube. */
    private boolean ring(QueryCollector out, Ball ball, int dy, int shell)
    {
        for (int dx = -shell; dx <= shell; dx++)
        {
            if (!position(out, ball, dx, dy, -shell)) return false;
            if (!position(out, ball, dx, dy, shell)) return false;
        }
        // Corners were covered above.
        for (int dz = -shell + 1; dz <= shell - 1; dz++)
        {
            if (!position(out, ball, -shell, dy, dz)) return false;
            if (!position(out, ball, shell, dy, dz)) return false;
        }
        return true;
    }

    /**
     * Offers one position if inside, measured from the true (sub-block) centre to the block centre.
     *
     * @return false once the collector is full
     */
    private boolean position(QueryCollector out, Ball ball, int dx, int dy, int dz)
    {
        // Vertical reject first: a tall thin column's walk cube is mostly outside it.
        if (ball.column)
        {
            double oy = dy + 0.5 - ball.fy;
            if (Math.abs(oy) > ball.tall) return true;

            double ox = dx + 0.5 - ball.fx;
            double oz = dz + 0.5 - ball.fz;
            if (ox * ox + oz * oz > ball.radiusSq) return true;

            // The web's weave test runs only after the cheap cylinder rejects.
            if (this.shape == WEB && !onWeb(ox, oz, this.spacing, this.spokes, ball.strand, ball.hub)) return true;
        }
        else if (ball.round || this.shape == LATTICE)
        {
            double ox = dx + 0.5 - ball.fx;
            double oy = dy + 0.5 - ball.fy;
            double oz = dz + 0.5 - ball.fz;

            // A trail measures to the nearest point of the path behind the centre instead.
            double distance = ball.points > 1 ? toPath(ball, ox, oy, oz) : ox * ox + oy * oy + oz * oz;

            if (ball.round && distance > ball.radiusSq) return true;

            if (this.shape == LATTICE && distance > ball.coreSq
                && !onLattice(ball, dx, dy, dz)) return true;
        }

        out.offer(ball.cx + dx, ball.cy + dy, ball.cz + dz);
        return !out.full(QueryKind.BLOCK);
    }

    /**
     * Whether a position lies on a cutting plane (every {@code Spacing} on each axis). World-aligned by
     * default; with {@code Align: Origin} planes sit {@code Spacing / 2} either side of the centre
     * block, leaving the sweeper in a whole centred cell.
     */
    private boolean onLattice(Ball ball, int dx, int dy, int dz)
    {
        if (!this.alignToOrigin)
        {
            return Math.floorMod(ball.cx + dx, this.spacing) == 0
                || Math.floorMod(ball.cy + dy, this.spacing) == 0
                || Math.floorMod(ball.cz + dz, this.spacing) == 0;
        }

        int half = this.spacing / 2;
        return Math.floorMod(dx + half, this.spacing) == 0
            || Math.floorMod(dy + half, this.spacing) == 0
            || Math.floorMod(dz + half, this.spacing) == 0;
    }

    /**
     * Whether a position is on the web: the hub, a ring every {@code spacing}, or a spoke. Spokes use
     * perpendicular distance {@code r * sin(dTheta)} so strands keep constant width outward (an angular
     * tolerance would widen them). Public static for {@code QueryGeometryTest}.
     *
     * @param ox      offset east of the web's centre, in blocks
     * @param oz      offset south of it
     * @param spacing blocks between concentric rings
     * @param spokes  radials running out of the hub
     * @param strand  half-width of a strand, in blocks
     * @param hub     radius of the solid disc at the middle
     */
    public static boolean onWeb(double ox, double oz, int spacing, int spokes, double strand, double hub)
    {
        double r = Math.sqrt(ox * ox + oz * oz);
        if (r <= hub) return true;

        // Nearest ring (radius n * spacing).
        double ring = Math.round(r / spacing) * (double) spacing;
        if (ring > 0.0 && Math.abs(r - ring) <= strand) return true;

        // Angular deviation to the nearest spoke, at most half a share.
        double share = (Math.PI * 2.0) / spokes;
        double angle = Math.atan2(oz, ox);
        double past = angle - Math.floor(angle / share) * share;
        double deviation = Math.min(past, share - past);

        return r * Math.sin(deviation) <= strand;
    }

    /** A cut along the look, stepped at {@link #STEP} with the thickness cube swept per step (repeats allowed). */
    private void line(QueryCollector out, AbilityContext ctx, Vector3d from)
    {
        Vector3d direction = Aim.direction(ctx);
        if (direction == null) return;

        double reach = this.length != null ? this.length.get(ctx) : 8.0;
        int thick = this.thickness != null ? (int) Math.floor(this.thickness.get(ctx)) : 0;
        if (reach <= 0.0) return;

        for (double travelled = 0.0; travelled <= reach; travelled += STEP)
        {
            int x = (int) Math.floor(from.x + direction.x * travelled);
            int y = (int) Math.floor(from.y + direction.y * travelled);
            int z = (int) Math.floor(from.z + direction.z * travelled);

            for (int dy = -thick; dy <= thick; dy++)
            {
                for (int dx = -thick; dx <= thick; dx++)
                {
                    for (int dz = -thick; dz <= thick; dz++)
                    {
                        out.offer(x + dx, y + dy, z + dz);
                        if (out.full(QueryKind.BLOCK)) return;
                    }
                }
            }
        }
    }

    /**
     * A flat cut plane along the aim at the sweeper's roll: {@code Length} ahead, {@code Width} and
     * {@code Height} (default 0, one block thin) in the blade's own frame.
     *
     * <p>Walked as an oriented lattice (a thin blade is mostly empty bounding box), near to far, so a
     * budget-truncated cut is shorter rather than gapped.
     */
    private void blade(QueryCollector out, AbilityContext ctx, Vector3d from)
    {
        Vector3d forward = new Vector3d();
        Vector3d right = new Vector3d();
        Vector3d up = new Vector3d();
        if (!Aim.basis(ctx, forward, right, up)) return;

        double reach = this.length != null ? this.length.get(ctx) : 8.0;
        if (reach <= 0.0) return;

        double across = this.width != null ? Math.max(0.0, this.width.get(ctx)) : 0.0;
        double tall = this.height != null ? Math.max(0.0, this.height.get(ctx)) : 0.0;

        // To the far corner, matching what the walk can produce.
        out.range(Math.sqrt(reach * reach + across * across + tall * tall));

        for (double along = 0.0; along <= reach; along += STEP)
        {
            double ax = from.x + forward.x * along;
            double ay = from.y + forward.y * along;
            double az = from.z + forward.z * along;

            for (double side = -across; side <= across + 1.0e-9; side += STEP)
            {
                double bx = ax + right.x * side;
                double by = ay + right.y * side;
                double bz = az + right.z * side;

                for (double rise = -tall; rise <= tall + 1.0e-9; rise += STEP)
                {
                    out.offer((int) Math.floor(bx + up.x * rise),
                        (int) Math.floor(by + up.y * rise),
                        (int) Math.floor(bz + up.z * rise));
                    if (out.full(QueryKind.BLOCK)) return;
                }
            }
        }
    }
}
