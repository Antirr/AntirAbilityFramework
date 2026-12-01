package me.antir.abilityframework.builtin.radial.ui;

import me.antir.abilityframework.builtin.radial.RadialContext;
import me.antir.abilityframework.builtin.radial.RadialNode;
import me.antir.abilityframework.builtin.radial.RadialSlice;
import me.antir.abilityframework.builtin.radial.component.RadialLayout;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the wheel currently is: where the player has drilled to, and — after {@link #layout} — the
 * resolved slice sitting in every one of the {@value #TOTAL_SLOTS} template slots.
 *
 * <p>This is the half of the wheel that decides WHAT should be on screen. {@link RadialPage} is
 * the half that gets it there. Keeping them apart is what makes the diff possible at all: the page
 * can lay out a new frame, compare it to what it last sent, and write only the difference, because
 * laying out no longer means writing.
 *
 * <h2>Depth is a trail, and a slot's ring index is its depth</h2>
 * {@link #trail} is the chain of slices drilled through: empty on a plain wheel, one entry once a
 * slice is expanded, two once one of ITS children is. Ring {@code n} draws the children of
 * {@code trail[n - 1]}, so a slot's ring index IS its depth — {@code slot / MAX_SLICES} — and a
 * click never has to be matched back to a level by anything else.
 *
 * <p>{@link WedgeAtlas#RING_COUNT} caps that at three rings, and the cap is about pixels rather
 * than about this class. The wheel lives in a fixed {@value WedgeAtlas#CANVAS}px square (roughly a
 * 1080p screen's full height, so it cannot simply grow) and a slice's stacked icon, caption and
 * badge need ~95px of radial thickness to stay readable. Three rings plus a hub is what that
 * budget buys.
 *
 * <h2>Children fan, they do not ring</h2>
 * Expanding a slice puts its children in a contiguous arc of FIXED-width sectors centred on that
 * slice, not in a full ring of their own. Beyond looking right — the children visibly grow out of
 * what was clicked — it is what keeps the wheel usable: a click lands on a wedge's bounding BOX,
 * so spreading two children over the circle would make each a half-ring whose box covers the whole
 * opposite side and eats every slice under it.
 *
 * <h2>Nine, then pages</h2>
 * A ring holds at most {@value #MAX_SLICES} slices. Past that the wheel pages rather than dropping
 * entries on the floor. The single pager drives the DEEPEST drawn ring, which is the one the player
 * is reading — one control, and no ambiguity about what it is about to page.
 */
public final class RadialFrame
{
    /** Slices per ring, per page. Nine is the practical ceiling for angular separation. */
    public static final int MAX_SLICES = WedgeAtlas.MAX_SLICES;
    /** How deep a drill-in can go: ring 0 plus the child rings above it. */
    public static final int MAX_DEPTH = WedgeAtlas.RING_COUNT;
    /** Template slot ids run ring by ring: 0..8 is ring 0, 9..17 ring 1, 18..26 ring 2. */
    public static final int TOTAL_SLOTS = MAX_SLICES * MAX_DEPTH;

    private final String menuId;
    private final List<RadialNode> roots;
    private final String title;

    /** {@code trail[n]} was expanded out of ring {@code n}; its children are drawn in ring {@code n + 1}. */
    private final List<RadialNode> trail = new ArrayList<>();
    /** Current page per ring, indexed by depth. */
    private final int[] pages = new int[MAX_DEPTH];

    /**
     * Children, resolved at most once per wheel session.
     *
     * <p>Identity-keyed rather than id-keyed because two nodes in different rings may legitimately
     * share an id — an ability and one of its own states — and folding them together would fan the
     * wrong subtree out of one of them. The wheel this replaces cached children in two places at
     * once (on the node, and again inside its category helper) with neither keyed to anything, so a
     * node reused across two players held whichever list was asked for first.
     */
    private final Map<RadialNode, List<RadialNode>> childCache = new IdentityHashMap<>();

    /** Reused across every slice of a frame, so a rebuild allocates the records and nothing else. */
    private final RadialSlice.Builder scratch = RadialSlice.builder();

    // ---- the laid-out frame ----
    final RadialNode[] nodes = new RadialNode[TOTAL_SLOTS];
    final RadialSlice[] slices = new RadialSlice[TOTAL_SLOTS];
    /**
     * A slot's geometry folded into one comparable number — everything the box, the two masks, the
     * content radius and the centroid angle are derived from. The page diffs on this rather than on
     * four parallel arrays, and it is exact rather than approximate: ring 0's look is fully
     * determined by (count, index) and a child ring's by (level, angle key).
     */
    final long[] geometry = new long[TOTAL_SLOTS];
    final int[][] box = new int[TOTAL_SLOTS][];
    final String[] fillMask = new String[TOTAL_SLOTS];
    final String[] rimMask = new String[TOTAL_SLOTS];
    final double[] angle = new double[TOTAL_SLOTS];
    final int[] contentRadius = new int[TOTAL_SLOTS];

    /** The deepest drawn ring's paging — the only one whose page number means anything. */
    int focusPage;
    int focusPageCount;
    /** What the hub is currently titled: the menu, or the branch whose children are on screen. */
    String hubTitle;

    private final double[] ringAngles = new double[MAX_SLICES];

    public RadialFrame(@Nonnull String menuId, @Nonnull String title, @Nonnull List<RadialNode> roots)
    {
        this.menuId = menuId;
        this.title = title;
        this.roots = roots;
        this.hubTitle = title;
    }

    // ======================== LAYOUT ========================
    /**
     * Resolves every node and places it, ring by ring.
     *
     * <p>The walk outward stops early — truncating the trail as it goes — the moment a level's
     * parent is not among what that level actually drew: a page turn re-seats a whole ring, and an
     * expansion whose parent is no longer on screen has nothing left to belong to.
     */
    public void layout(@Nonnull RadialContext ctx)
    {
        java.util.Arrays.fill(nodes, null);
        java.util.Arrays.fill(slices, RadialSlice.HIDDEN);
        java.util.Arrays.fill(geometry, 0L);

        List<RadialNode> shown = seat(visible(roots, ctx, true), 0);
        placeRing(ctx, shown);

        int level = 0;
        while (level < trail.size())
        {
            int index = indexOf(shown, trail.get(level));
            if (index < 0)
            {
                truncate(level);
                break;
            }

            int child = level + 1;
            shown = seat(visible(children(trail.get(level), ctx), ctx, false), child);
            placeFan(ctx, child, shown, angle[level * MAX_SLICES + index]);
            level++;
        }

        focusPage = pages[trail.size()];
        hubTitle = trail.isEmpty() ? title : slices[slotOfTrailTop()].label();
    }

    /**
     * The menu's own entries: {@code count} sectors covering the full circle, in ring 0.
     *
     * <p>Each wedge's box comes straight from {@link WedgeAtlas} — the exact rectangle the renderer
     * drew that mask into — rather than from geometry recomputed here, so the art and its anchor
     * cannot disagree.
     */
    private void placeRing(RadialContext ctx, List<RadialNode> shown)
    {
        int count = shown.size();
        RadialGeometry.angles(count, ringAngles);
        for (int i = 0; i < count; i++)
        {
            int[] bounds = WedgeAtlas.bounds(count, i);
            if (bounds == null) continue;

            place(ctx, i, shown.get(i), bounds, WedgeAtlas.fill(count, i), WedgeAtlas.rim(count, i),
                ringAngles[i], WedgeAtlas.contentRadius(0), innerGeometry(count, i));
        }
    }

    /**
     * One level's children, fanned OUT OF their parent: a contiguous arc of fixed-width sectors
     * centred on the parent's own direction, sitting in the annulus just beyond the parent's ring.
     */
    private void placeFan(RadialContext ctx, int level, List<RadialNode> shown, double parentDegrees)
    {
        // Snap ONCE, here, and derive every child from the result. The child rings only ship art on
        // WedgeAtlas.OUTER_GRID — the unsnapped set of reachable angles needed 176 MB of the
        // client's texture atlas and crashed loading. Snapping the base keeps the fan perfectly
        // even; snapping each child instead would let neighbours round apart and leave a ragged gap
        // between two wedges that should sit flush.
        double base = WedgeAtlas.snapOuter(parentDegrees);

        int count = shown.size();
        int slotBase = level * MAX_SLICES;
        for (int k = 0; k < count; k++)
        {
            double degrees = base + (k - (count - 1) / 2.0) * WedgeAtlas.OUTER_SWEEP;
            int key = WedgeAtlas.key(degrees);
            int[] bounds = WedgeAtlas.outerBounds(level, key);
            if (bounds == null) continue;

            place(ctx, slotBase + k, shown.get(k), bounds,
                WedgeAtlas.outerFill(level, key), WedgeAtlas.outerRim(level, key),
                degrees, WedgeAtlas.contentRadius(level), outerGeometry(level, key));
        }
    }

    private void place(RadialContext ctx, int slot, RadialNode node, int[] bounds,
                       String fill, String rim, double degrees, int radius, long geometryKey)
    {
        nodes[slot] = node;
        slices[slot] = resolve(node, ctx);
        box[slot] = bounds;
        fillMask[slot] = fill;
        rimMask[slot] = rim;
        angle[slot] = degrees;
        contentRadius[slot] = radius;
        geometry[slot] = geometryKey;
    }

    // ======================== RESOLUTION ========================
    /**
     * One node's slice for this frame, with {@code branch} and the empty-branch auto-hide applied.
     *
     * <p>A node becomes a branch by actually having visible children, not by declaring that it
     * might. That is the same reading that decides whether it draws at all, so a category cannot
     * occupy a ring position with nothing behind it, and the expand/select decision cannot disagree
     * with what the player can see.
     */
    @Nonnull
    private RadialSlice resolve(RadialNode node, RadialContext ctx)
    {
        scratch.reset();
        node.resolve(ctx, scratch);
        RadialSlice slice = scratch.build();

        List<RadialNode> kids = children(node, ctx);
        if (kids.isEmpty()) return slice;

        boolean any = false;
        for (int i = 0; i < kids.size() && !any; i++) any = isVisible(kids.get(i), ctx);
        return slice.asBranch(any).asVisible(slice.visible() && any);
    }

    /** Resolves a node purely to read its visibility — the auto-hide probe, one level deep. */
    private boolean isVisible(RadialNode node, RadialContext ctx)
    {
        scratch.reset();
        node.resolve(ctx, scratch);
        return scratch.build().visible();
    }

    @Nonnull
    private List<RadialNode> children(RadialNode node, RadialContext ctx) {
        return childCache.computeIfAbsent(node, n -> n.children(ctx));
    }

    /**
     * Drops nodes that resolved hidden, and — in ring 0 only — applies the player's saved
     * arrangement.
     *
     * <p>Ordering is ring 0's alone because that is the level a player arranges: a child fan is the
     * author's declaration order, and letting a saved order reach into it would mean remembering an
     * arrangement per branch of every wheel.
     */
    @Nonnull
    private List<RadialNode> visible(List<RadialNode> candidates, RadialContext ctx, boolean ordered)
    {
        List<RadialNode> out = new ArrayList<>(candidates.size());
        for (RadialNode node : candidates)
        {
            RadialSlice slice = resolve(node, ctx);
            if (slice.visible()) out.add(node);
        }
        if (!ordered || out.size() < 2) return out;

        RadialLayout layout = ctx.store().getComponent(ctx.ref(), RadialLayout.getComponentType());
        return layout == null ? out : layout.apply(menuId, out, RadialNode::orderKey);
    }

    /** The page's worth of a ring, with the stored page number clamped into range on the way. */
    @Nonnull
    private List<RadialNode> seat(List<RadialNode> entries, int level)
    {
        int count = Math.max(1, (entries.size() + MAX_SLICES - 1) / MAX_SLICES);
        int page = Math.max(0, Math.min(pages[level], count - 1));
        pages[level] = page;
        focusPageCount = count;

        int from = page * MAX_SLICES;
        if (from >= entries.size()) return List.of();
        return entries.subList(from, Math.min(entries.size(), from + MAX_SLICES));
    }

    // ======================== NAVIGATION ========================
    @Nullable
    public RadialNode nodeAt(int slot)
    {
        if (slot < 0 || slot >= TOTAL_SLOTS) return null;
        return nodes[slot];
    }

    @Nonnull
    public RadialSlice sliceAt(int slot)
    {
        if (slot < 0 || slot >= TOTAL_SLOTS) return RadialSlice.HIDDEN;
        return slices[slot];
    }

    /** The id this wheel was opened under — what a caller asks to tell one wheel from another. */
    @Nonnull
    public String menuId() {
        return this.menuId;
    }

    public boolean isDrilled() {
        return !trail.isEmpty();
    }

    public int depth() {
        return trail.size();
    }

    /** Whether there is a ring beyond this slot's for its children to be drawn into. */
    public static boolean hasRoomToExpand(int slot) {
        return slot / MAX_SLICES + 1 < MAX_DEPTH;
    }

    /**
     * Fans a slice's children into the next ring out.
     *
     * <p>Expanding from a slice SHALLOWER than the current drill-in replaces everything above it:
     * having gone Utility &gt; Vows &gt; Sure-Hit, clicking a different root ability should show
     * that ability's children, not leave two orphaned rings from the branch that was abandoned.
     *
     * @return false when there is no ring left to fan into
     */
    public boolean expand(@Nonnull RadialNode node, int slot)
    {
        int level = slot / MAX_SLICES;
        if (level + 1 >= MAX_DEPTH) return false;
        if (level < trail.size() && trail.get(level) == node) return false;

        truncate(level);
        trail.add(node);
        pages[level + 1] = 0;
        return true;
    }

    /**
     * Steps back out by ONE ring rather than all the way to the root. With three rings the wheel
     * can be two deep, and a Back that jumped straight home would make the middle ring somewhere
     * you can only leave by starting the drill-in over.
     */
    public boolean collapse()
    {
        if (trail.isEmpty()) return false;
        trail.remove(trail.size() - 1);
        return true;
    }

    /**
     * Folds every ring away at once, back to the roots.
     *
     * <p>What a HOVER-driven wheel needs and a clicked one does not: the cursor leaving a branch for
     * one of its siblings is not a step back, it is the branch being abandoned outright, and
     * unwinding it one ring per frame would show the player rings they never asked for on the way.
     *
     * @return false when nothing was open
     */
    public boolean collapseAll()
    {
        if (trail.isEmpty()) return false;
        truncate(0);
        return true;
    }

    /**
     * Turns the DEEPEST drawn ring — the one whose entries the player is looking at. Nothing is
     * drawn beyond it, so unlike a wheel that paged an inner ring there is no expansion left for
     * the turn to orphan.
     */
    public void turnPage(int delta)
    {
        int focus = trail.size();
        pages[focus] = Math.max(0, pages[focus] + delta);
    }

    private void truncate(int depth)
    {
        while (trail.size() > depth) trail.remove(trail.size() - 1);
    }

    /** Identity comparison: two distinct nodes may share an id, and only one of them was clicked. */
    private static int indexOf(List<RadialNode> nodes, RadialNode node)
    {
        for (int i = 0; i < nodes.size(); i++)
            if (nodes.get(i) == node) return i;
        return -1;
    }

    /** The slot the deepest trail entry was drawn in — the branch the hub is named after. */
    private int slotOfTrailTop()
    {
        int level = trail.size() - 1;
        RadialNode top = trail.get(level);
        int base = level * MAX_SLICES;
        for (int i = 0; i < MAX_SLICES; i++)
            if (nodes[base + i] == top) return base + i;
        return base;
    }

    // ======================== GEOMETRY KEYS ========================
    /** Ring 0's look is fully determined by how many slices share the ring and which one this is. */
    private static long innerGeometry(int count, int index) {
        return (1L << 32) | ((long) count << 8) | index;
    }

    /** A child ring's by its level and the angle its art was rendered under. */
    private static long outerGeometry(int level, int key) {
        return (2L << 32) | ((long) level << 16) | key;
    }
}
