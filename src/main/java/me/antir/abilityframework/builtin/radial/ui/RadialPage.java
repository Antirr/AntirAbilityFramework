package me.antir.abilityframework.builtin.radial.ui;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.packets.interface_.CustomPageLifetime;
import com.hypixel.hytale.protocol.packets.interface_.CustomUIEventBindingType;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.entities.player.pages.InteractiveCustomUIPage;
import com.hypixel.hytale.server.core.ui.PatchStyle;
import com.hypixel.hytale.server.core.ui.Value;
import com.hypixel.hytale.server.core.ui.builder.EventData;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.radial.RadialContext;
import me.antir.abilityframework.builtin.radial.RadialNode;
import me.antir.abilityframework.builtin.radial.RadialSlice;
import me.antir.abilityframework.util.PageUtil;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.List;

/**
 * The wheel on screen: a ring of up to {@value RadialFrame#MAX_SLICES} pie slices, a fan of an
 * expanded slice's children growing out of it, a fan of THEIR children growing out of that, and a
 * hub that doubles as the hovered-slice readout and the cancel target.
 *
 * <p>Everything about WHAT is on the wheel lives in {@link RadialFrame}. This class is transport:
 * it turns a laid-out frame into client commands, turns client events back into navigation, and —
 * the part that earns its keep — sends only what actually changed.
 *
 * <h2>The wheel only sends what moved</h2>
 * {@link #build} is the one full send, at open. Everything after it goes through {@link #refresh},
 * which lays out a new frame and compares it slot by slot against {@link #sent} — the last frame
 * the client was told about. A record's {@code equals} does the comparison, and
 * {@link RadialSlice}'s four group tests decide which of a slot's layers to rewrite.
 *
 * <p>What that buys, concretely: flipping one toggle on a configurator wheel used to re-push all
 * {@value RadialFrame#TOTAL_SLOTS} slots at around ten commands each, plus four more for every
 * empty slot, because a rebuild had no way to know what had changed. Now it sends the six commands
 * belonging to the one tile that moved. That is also the only reason {@link #refresh} can be called
 * on a timer at all — a cooldown frame touches the two slices whose countdown ticked over.
 *
 * <h2>Slices are real wedges</h2>
 * Each slice is an annular sector drawn from a mask picked at runtime out of {@link WedgeAtlas} —
 * one rendered set per slice count, so two entries become two half-rings and nine become ninths.
 * All four button states carry the same mask and differ only in tint, so hovering lights the whole
 * wedge on the CLIENT with no server round trip. That matters more than it sounds: a wheel whose
 * highlight has to travel to the server and back feels broken however fast the link is.
 *
 * <h2>Bindings are placed once</h2>
 * Every slot is bound at open, for the life of the page, and a click on a slice that is hidden or
 * read-only is refused HERE instead. The wheel this replaces re-sent bindings on every rebuild and
 * omitted them for read-only slices, which made the binding set part of the diff — and an
 * incremental send has no way to retract a binding it placed earlier. Refusing server-side costs
 * one ignored packet and makes the client's view of the page immutable.
 *
 * <h2>What this cannot do</h2>
 * Hit-testing is rectangular. The engine's own wheels test the mouse ANGLE against a slice pitch,
 * but that widget is native and unreachable from a custom page, so what actually receives a click
 * is each wedge's bounding BOX. The wedge is drawn correctly; its hit area is the rectangle around
 * it, which means neighbouring slices overlap near the corners and the later-declared one wins
 * there. Nine per ring is the cap for the same reason.
 *
 * <p>Three things keep that slop tolerable: children are fixed-width rather than ring-spread, the
 * hub's own button covers the dead zone so central clicks cancel instead of hitting whichever
 * wedge's corner reaches furthest in, and each ring is declared after the one inside it so the
 * smaller, deeper boxes win wherever two overlap. What remains is a band of a few degrees either
 * side of a boundary where a click can land on the neighbour, and short of the engine exposing
 * angular hit-testing there is no way to close it.
 */
public class RadialPage extends InteractiveCustomUIPage<RadialPage.Event>
{
    /** How long after expanding a branch a second left-click on it counts as a double-click. */
    private static final float DOUBLE_CLICK_SECONDS = 0.4f;

    /**
     * Whether crossing a branch fans it open without a click.
     *
     * <p>OFF by default, and deliberately so: hover-expand reads well on a wheel of stable
     * categories but turns twitchy on this one, because hit-testing is rectangular and a cursor
     * travelling to a far slice can clip the bounding boxes of branches it never meant to open.
     * Left in as one switch rather than deleted, since the behaviour itself is sound and the
     * geometry is what is not ready for it.
     *
     * <p>The DEFAULT for a wheel that does not say. A wheel opened through {@link #open(Store, Ref,
     * String, String, List, Listener, boolean)} says for itself, because whether crossing a branch
     * should open it is a property of the wheel and not of the server: a mode wheel held open under
     * a finger is explored by moving the cursor and has nowhere else to put its sub-options, while a
     * cast wheel of twenty-seven abilities is exactly the geometry described above.
     */
    public static volatile boolean hoverExpands = false;

    // ---- actions on the wire ----
    private static final String ACTION_SELECT = "select";
    private static final String ACTION_SECONDARY = "secondary";
    private static final String ACTION_HOVER = "hover";
    private static final String ACTION_UNHOVER = "unhover";
    private static final String ACTION_BACK = "back";
    private static final String ACTION_CLOSE = "close";
    private static final String ACTION_PREV = "prev";
    private static final String ACTION_NEXT = "next";

    /**
     * Fired after a leaf slice is picked, in addition to the node's own action. For the caller that
     * wants one place to react to "the player chose something" rather than repeating itself in
     * every node.
     */
    @FunctionalInterface
    public interface Listener
    {
        void onPicked(@Nonnull RadialContext ctx, @Nonnull RadialNode node, boolean secondary);
    }

    private final RadialFrame frame;

    /**
     * The id this wheel was opened under.
     *
     * <p>For a caller asking "is the page this player has open MINE" — a system propping something up
     * for the length of one particular wheel needs to know when that wheel has been replaced by
     * another, not merely when every wheel has gone.
     */
    @Nonnull
    public String menuId() {
        return frame.menuId();
    }
    @Nullable
    private final Listener listener;

    // ---- what the client was last told, and therefore what a diff is against ----
    private final RadialSlice[] sent = new RadialSlice[RadialFrame.TOTAL_SLOTS];
    private final long[] sentGeometry = new long[RadialFrame.TOTAL_SLOTS];
    private String sentTitle = "";
    private boolean sentBack;
    private String sentPageLabel = "";
    private boolean sentPager;
    private String sentName = "";
    private String sentDesc = "";
    private String sentCost = "";
    private boolean sentCostBlocked;

    /** Whether THIS wheel fans a branch open when the cursor crosses it. */
    private boolean expandsOnHover = hoverExpands;

    /** Template slot the cursor is currently over, or -1. */
    private int hoverSlot = -1;
    /** Slot of the last left-click on a BRANCH, and when — the double-click window's whole state. */
    private int lastExpandSlot = -1;
    private long lastExpandTick = Long.MIN_VALUE;

    /**
     * Whether the event being handled right now has already been answered with a packet.
     *
     * <p>Every client event has to be, and most of the wheel's answers are conditional — a refresh
     * that found no difference, a readout that was already saying the right thing, a hover over a
     * slot that is not there. See {@link #handleDataEvent}.
     */
    private boolean answered;

    public RadialPage(@Nonnull PlayerRef playerRef, @Nonnull String menuId, @Nonnull String title,
                      @Nonnull List<RadialNode> roots, @Nullable Listener listener)
    {
        super(playerRef, CustomPageLifetime.CanDismiss, Event.CODEC);
        this.frame = new RadialFrame(menuId, title, roots);
        this.listener = listener;
        Arrays.fill(sent, RadialSlice.HIDDEN);
    }

    // ======================== OPENING ========================
    /**
     * Opens the wheel for an entity. Returns false when the entity is not a player or the menu has
     * nothing visible to show, so the caller can decide whether that deserves a message — an empty
     * wheel is worse than no wheel.
     */
    public static boolean open(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> entity,
                               @Nonnull String menuId, @Nonnull String title,
                               @Nonnull List<RadialNode> nodes, @Nullable Listener listener)
    {
        return open(store, entity, menuId, title, nodes, listener, hoverExpands);
    }

    /**
     * The same, with this wheel's own answer to whether crossing a branch fans it open.
     *
     * <p>Separate rather than a field on the node list because it is a property of the WHEEL: one
     * surface either invites the cursor into its sub-options or it does not, and two nodes on the
     * same wheel disagreeing about it would read as one of them being broken.
     */
    public static boolean open(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> entity,
                               @Nonnull String menuId, @Nonnull String title,
                               @Nonnull List<RadialNode> nodes, @Nullable Listener listener,
                               boolean expandsOnHover)
    {
        PlayerRef playerRef = store.getComponent(entity, PlayerRef.getComponentType());
        Player player = store.getComponent(entity, Player.getComponentType());
        if (playerRef == null || player == null || nodes.isEmpty()) return false;

        // Laid out before it is opened, so a wheel whose every entry resolved hidden is never put
        // on screen at all. The frame is thrown away; the page lays out again on its first build.
        RadialFrame probe = new RadialFrame(menuId, title, nodes);
        probe.layout(new RadialContext(entity, store));
        if (probe.nodeAt(0) == null) return false;

        RadialPage page = new RadialPage(playerRef, menuId, title, nodes, listener);
        page.expandsOnHover = expandsOnHover;
        player.getPageManager().openCustomPage(entity, store, page);
        OPEN.add(page);
        return true;
    }

    /**
     * Every wheel currently up, so a ticker can advance their cooldowns without querying the world
     * for players and asking each one what page it has open.
     *
     * <p>Entries are added at open and dropped either when the page is dismissed or when the tick
     * finds it is no longer the player's page. Both are needed: {@link #onDismiss} covers the
     * ordinary close, and the sweep covers a page replaced by another without one.
     */
    private static final List<RadialPage> OPEN = new java.util.ArrayList<>();

    /**
     * How often an open wheel re-resolves, in ticks. Five times a second is enough for a countdown
     * caption showing tenths, and each pass sends only the slices whose badge actually moved — on a
     * wheel with nothing recovering it sends nothing at all.
     */
    public static volatile int refreshTicks = 4;

    /**
     * Advances every open wheel. Called once per tick by the framework's ticker; wheels only
     * re-resolve on the {@link #refreshTicks} cadence, and a pass that finds nothing changed sends
     * no packet.
     */
    public static void tickOpen(@Nonnull Store<EntityStore> store, long tick)
    {
        if (OPEN.isEmpty()) return;

        boolean due = refreshTicks > 0 && tick % refreshTicks == 0;
        for (int i = OPEN.size() - 1; i >= 0; i--)
        {
            RadialPage page = OPEN.get(i);
            Ref<EntityStore> ref = page.playerRef.getReference();
            if (ref == null || !ref.isValid())
            {
                OPEN.remove(i);
                continue;
            }

            // Every world ticks this list, so a page is advanced only by the world it is actually
            // in — otherwise a two-world server would refresh each wheel once per world per tick.
            Store<EntityStore> owner = ref.getStore();
            if (owner != store) continue;
            if (openFor(owner, ref) != page)
            {
                OPEN.remove(i);
                continue;
            }
            if (due) page.refresh();
        }
    }

    @Override
    public void onDismiss(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store)
    {
        OPEN.remove(this);
    }

    /** True when this player's open custom page is already a wheel — a hold must not restack it. */
    public static boolean isOpenFor(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> entity)
    {
        Player player = store.getComponent(entity, Player.getComponentType());
        return player != null && player.getPageManager().getCustomPage() instanceof RadialPage;
    }

    /** This player's open wheel, for a ticker that wants to advance its cooldowns. */
    @Nullable
    public static RadialPage openFor(@Nonnull Store<EntityStore> store, @Nonnull Ref<EntityStore> entity)
    {
        Player player = store.getComponent(entity, Player.getComponentType());
        if (player == null) return null;
        return player.getPageManager().getCustomPage() instanceof RadialPage page ? page : null;
    }

    // ======================== BUILD ========================
    /**
     * The one full send. Writes every slot, places every binding, and records the result as the
     * baseline the first {@link #refresh} will diff against.
     */
    @Override
    public void build(@Nonnull Ref<EntityStore> ref, @Nonnull UICommandBuilder cb,
                      @Nonnull UIEventBuilder eb, @Nonnull Store<EntityStore> store)
    {
        cb.append(RadialTemplate.PATH);

        frame.layout(new RadialContext(ref, store));
        for (int slot = 0; slot < RadialFrame.TOTAL_SLOTS; slot++) writeSlot(cb, slot, true);
        writeHub(cb, true);
        bindAll(eb);
        record();
    }

    /**
     * Lays out again and sends the difference. Everything that changes the wheel without reopening
     * it comes through here: a drill-in, a page turn, a toggle that left the menu up, and a
     * cooldown tick.
     */
    public void refresh()
    {
        Ref<EntityStore> ref = playerRef.getReference();
        if (ref == null || !ref.isValid()) return;

        frame.layout(new RadialContext(ref, ref.getStore()));

        UICommandBuilder cb = new UICommandBuilder();
        boolean any = false;
        for (int slot = 0; slot < RadialFrame.TOTAL_SLOTS; slot++) any |= writeSlot(cb, slot, false);
        any |= writeHub(cb, false);
        if (!any) return;

        record();
        this.answered = true;
        sendUpdate(cb, null, false);
    }

    /** Snapshots the frame as what the client now holds. */
    private void record()
    {
        System.arraycopy(frame.slices, 0, sent, 0, RadialFrame.TOTAL_SLOTS);
        System.arraycopy(frame.geometry, 0, sentGeometry, 0, RadialFrame.TOTAL_SLOTS);
    }

    // ======================== SLOT WRITING ========================
    /**
     * Brings one slot up to date.
     *
     * <p>A slot whose geometry moved is rewritten whole rather than layer by layer: the wedge
     * masks, the cooldown bar's mask and every content anchor are all derived from the box, so
     * there is nothing left to reuse once it changes.
     *
     * @return whether anything was written
     */
    private boolean writeSlot(UICommandBuilder cb, int slot, boolean force)
    {
        RadialSlice now = frame.slices[slot];
        RadialSlice was = sent[slot];
        boolean moved = force || frame.geometry[slot] != sentGeometry[slot];

        if (!now.visible())
        {
            if (!was.visible() && !force) return false;
            hideSlot(cb, slot);
            return true;
        }

        if (moved || !was.visible())
        {
            cb.setObject(RadialTemplate.SLOT_ANCHOR[slot], RadialGeometry.anchor(
                frame.box[slot][0], frame.box[slot][1], frame.box[slot][2], frame.box[slot][3]));
            cb.set(RadialTemplate.SLOT_VISIBLE[slot], true);
            writeContent(cb, slot, now, true);
            writeWedge(cb, slot, now);
            writeCooldown(cb, slot, now);
            return true;
        }

        boolean wrote = false;
        if (!now.sameContent(was))
        {
            // Anchors only when the stack's SHAPE changed: the caption sits higher when there is no
            // icon above it, and the badge only occupies a box while it has text.
            boolean reshaped = now.icon().isEmpty() != was.icon().isEmpty()
                || now.badge().isEmpty() != was.badge().isEmpty();
            writeContent(cb, slot, now, reshaped);
            wrote = true;
        }
        if (!now.sameWedge(was))
        {
            writeWedge(cb, slot, now);
            wrote = true;
        }
        if (!now.sameCooldown(was))
        {
            writeCooldown(cb, slot, now);
            wrote = true;
        }
        return wrote;
    }

    /**
     * The icon, caption and badge for a slice, stacked around its centroid.
     *
     * <p>These are siblings of the wedge rather than children because a wedge's anchor is its
     * BOUNDING BOX, whose centre is nowhere near the slice's visual centre — a quarter-ring's box
     * centre sits out in the corner where the slice isn't. Positioning them from the centroid angle
     * puts them where the eye expects instead.
     */
    private void writeContent(UICommandBuilder cb, int slot, RadialSlice slice, boolean withAnchors)
    {
        double degrees = frame.angle[slot];
        int radius = frame.contentRadius[slot];

        boolean hasIcon = !slice.icon().isEmpty();
        cb.set(RadialTemplate.ICON_VISIBLE[slot], hasIcon);
        if (hasIcon)
        {
            if (withAnchors)
                cb.setObject(RadialTemplate.ICON_ANCHOR[slot], RadialGeometry.boxAt(degrees, radius,
                    RadialGeometry.ICON_SIZE, RadialGeometry.ICON_SIZE, RadialGeometry.ICON_DY));

            cb.setObject(RadialTemplate.ICON_BACKGROUND[slot], slice.iconTint().isEmpty()
                ? new PatchStyle(Value.of(slice.icon()))
                : RadialGeometry.tinted(slice.icon(), slice.iconTint()));
        }

        String labelColor = slice.labelColor().isEmpty()
            ? RadialTheme.get().label(slice.interactive(), slice.active())
            : slice.labelColor();

        if (withAnchors)
            cb.setObject(RadialTemplate.LABEL_ANCHOR[slot], RadialGeometry.boxAt(degrees, radius,
                RadialGeometry.LABEL_WIDTH, RadialGeometry.LABEL_HEIGHT,
                hasIcon ? RadialGeometry.LABEL_DY : 0));

        cb.set(RadialTemplate.LABEL_VISIBLE[slot], true);
        cb.set(RadialTemplate.LABEL_TEXT[slot], slice.label());
        cb.set(RadialTemplate.LABEL_COLOR[slot], labelColor);

        boolean hasBadge = !slice.badge().isEmpty();
        cb.set(RadialTemplate.BADGE_VISIBLE[slot], hasBadge);
        if (hasBadge)
        {
            if (withAnchors)
                cb.setObject(RadialTemplate.BADGE_ANCHOR[slot], RadialGeometry.boxAt(degrees, radius,
                    RadialGeometry.BADGE_WIDTH, RadialGeometry.BADGE_HEIGHT, RadialGeometry.BADGE_DY));

            cb.set(RadialTemplate.BADGE_TEXT[slot], slice.badge());
        }
    }

    /**
     * One wedge: its four button states, its rim and its affordability wash.
     *
     * <p>All four states are always written together. A slot that held a read-only petal on the
     * previous drill-in would otherwise keep its dead hover tint once reused for something
     * clickable, and the states are the same three-way decision anyway.
     */
    private void writeWedge(UICommandBuilder cb, int slot, RadialSlice slice)
    {
        RadialTheme theme = RadialTheme.get();
        String mask = frame.fillMask[slot];
        boolean interactive = slice.interactive();
        boolean active = slice.active();

        cb.setObject(RadialTemplate.BUTTON_DEFAULT[slot],
            RadialGeometry.tinted(mask, theme.wedgeBase(interactive, active)));
        cb.setObject(RadialTemplate.BUTTON_HOVERED[slot],
            RadialGeometry.tinted(mask, theme.wedgeHovered(interactive, active)));
        cb.setObject(RadialTemplate.BUTTON_PRESSED[slot],
            RadialGeometry.tinted(mask, theme.wedgeDown(interactive, active)));
        cb.setObject(RadialTemplate.BUTTON_DISABLED[slot],
            RadialGeometry.tinted(mask, theme.wedgeReadonly));

        // The rim traces the wedge, so selection reads as the slice glowing at its edges rather
        // than as a rectangle drawn around a shape that is not a rectangle.
        cb.setObject(RadialTemplate.RIM_BACKGROUND[slot],
            RadialGeometry.tinted(frame.rimMask[slot], theme.rim(interactive, active)));

        cb.set(RadialTemplate.ERROR_VISIBLE[slot], !slice.affordable());
        if (!slice.affordable())
            cb.setObject(RadialTemplate.ERROR_BACKGROUND[slot],
                RadialGeometry.tinted(mask, theme.wedgeBlocked));
    }

    /**
     * The recovery sweep. It means "you cannot press this yet", so a pool with a charge still in
     * hand reports zero here and shows only its countdown badge.
     */
    private void writeCooldown(UICommandBuilder cb, int slot, RadialSlice slice)
    {
        boolean sweeping = slice.cooldown() > 0.0f;
        cb.set(RadialTemplate.COOLDOWN_VISIBLE[slot], sweeping);
        if (!sweeping) return;

        cb.setObject(RadialTemplate.COOLDOWN_BAR[slot],
            RadialGeometry.tinted(frame.fillMask[slot], RadialTheme.get().wedgeCooldown));
        cb.set(RadialTemplate.COOLDOWN_VALUE[slot], slice.cooldown());
    }

    private void hideSlot(UICommandBuilder cb, int slot)
    {
        cb.set(RadialTemplate.SLOT_VISIBLE[slot], false);
        cb.set(RadialTemplate.ICON_VISIBLE[slot], false);
        cb.set(RadialTemplate.LABEL_VISIBLE[slot], false);
        cb.set(RadialTemplate.BADGE_VISIBLE[slot], false);
    }

    // ======================== HUB ========================
    private boolean writeHub(UICommandBuilder cb, boolean force)
    {
        boolean wrote = false;

        // The DEEPEST branch names the hub, because that is the thing whose children are on screen.
        String title = frame.hubTitle != null ? frame.hubTitle : "";
        if (force || !title.equals(sentTitle))
        {
            cb.set(RadialTemplate.TITLE_TEXT, title);
            sentTitle = title;
            wrote = true;
        }

        boolean back = frame.isDrilled();
        if (force || back != sentBack)
        {
            cb.set(RadialTemplate.BACK_VISIBLE, back);
            sentBack = back;
            wrote = true;
        }

        boolean paged = frame.focusPageCount > 1;
        if (force || paged != sentPager)
        {
            cb.set(RadialTemplate.PAGER_VISIBLE, paged);
            sentPager = paged;
            wrote = true;
        }
        if (paged)
        {
            String label = (frame.focusPage + 1) + " / " + frame.focusPageCount;
            if (force || !label.equals(sentPageLabel))
            {
                cb.set(RadialTemplate.PAGE_LABEL, label);
                sentPageLabel = label;
                wrote = true;
            }
        }

        return writeReadout(cb, force) || wrote;
    }

    /**
     * The hovered slice's name, description and cost line.
     *
     * <p>Read straight off the frame rather than by asking the node again. That is not only cheaper
     * — it is the fix for a real inconsistency: the wheel this replaces re-queried the node on
     * hover, so a slice could report one affordability to its tile and a different one to the hub a
     * moment later.
     */
    private boolean writeReadout(UICommandBuilder cb, boolean force)
    {
        RadialSlice hovered = hoverSlot >= 0 ? frame.sliceAt(hoverSlot) : RadialSlice.HIDDEN;
        String name = hovered.label();
        String desc = hovered.description();
        // Cooldown wins the line when both apply: once something is recovering, "how long until I
        // can" is the more urgent question than "what does it cost".
        String cost = !hovered.badge().isEmpty() ? hovered.badge() + "s" : hovered.cost();
        boolean blocked = hoverSlot >= 0 && !hovered.affordable();

        boolean wrote = false;
        if (force || !name.equals(sentName))
        {
            cb.set(RadialTemplate.HOVER_NAME, name);
            sentName = name;
            wrote = true;
        }
        if (force || !desc.equals(sentDesc))
        {
            cb.set(RadialTemplate.HOVER_DESC, desc);
            sentDesc = desc;
            wrote = true;
        }
        if (force || !cost.equals(sentCost))
        {
            cb.set(RadialTemplate.HOVER_COST, cost);
            sentCost = cost;
            wrote = true;
        }
        if (force || blocked != sentCostBlocked)
        {
            RadialTheme theme = RadialTheme.get();
            cb.set(RadialTemplate.HOVER_COST_COLOR, blocked ? theme.costBlocked : theme.costAffordable);
            sentCostBlocked = blocked;
            wrote = true;
        }
        return wrote;
    }

    /** Only the hub's four labels — a hover must not re-send twenty-seven tiles. */
    private void sendReadout()
    {
        UICommandBuilder cb = new UICommandBuilder();
        if (!writeReadout(cb, false)) return;

        this.answered = true;
        sendUpdate(cb, null, false);
    }

    // ======================== BINDINGS ========================
    /**
     * Every slot and every hub control, bound once for the life of the page.
     *
     * <p>Hidden and read-only slices are bound too. An incremental update can add a binding but has
     * no way to retract one, so making the set depend on state would mean a slot that went
     * read-only kept the click binding it was given while it wasn't — the refusal has to live on
     * the server either way, so it may as well be the only place it lives.
     */
    private void bindAll(UIEventBuilder eb)
    {
        for (int slot = 0; slot < RadialFrame.TOTAL_SLOTS; slot++)
        {
            String button = RadialTemplate.BUTTON[slot];
            String id = Integer.toString(slot);
            eb.addEventBinding(CustomUIEventBindingType.Activating, button,
                EventData.of("Action", ACTION_SELECT).append("Slot", id), false);
            eb.addEventBinding(CustomUIEventBindingType.RightClicking, button,
                EventData.of("Action", ACTION_SECONDARY).append("Slot", id), false);
            eb.addEventBinding(CustomUIEventBindingType.MouseEntered, button,
                EventData.of("Action", ACTION_HOVER).append("Slot", id), false);
            eb.addEventBinding(CustomUIEventBindingType.MouseExited, button,
                EventData.of("Action", ACTION_UNHOVER).append("Slot", id), false);
        }

        eb.addEventBinding(CustomUIEventBindingType.Activating, RadialTemplate.BACK_BUTTON,
            EventData.of("Action", ACTION_BACK), false);
        eb.addEventBinding(CustomUIEventBindingType.Activating, RadialTemplate.CANCEL_BUTTON,
            EventData.of("Action", ACTION_CLOSE), false);
        eb.addEventBinding(CustomUIEventBindingType.Activating, RadialTemplate.PREV_BUTTON,
            EventData.of("Action", ACTION_PREV), false);
        eb.addEventBinding(CustomUIEventBindingType.Activating, RadialTemplate.NEXT_BUTTON,
            EventData.of("Action", ACTION_NEXT), false);
    }

    // ======================== EVENTS ========================
    @Override
    public void handleDataEvent(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store, @Nonnull Event data)
    {
        if (!ref.isValid()) return;

        this.answered = false;

        RadialContext ctx = new RadialContext(ref, store);
        String action = data.action != null ? data.action : "";
        switch (action)
        {
            case ACTION_SELECT -> pick(ctx, slotOf(data), false);
            case ACTION_SECONDARY -> pick(ctx, slotOf(data), true);
            case ACTION_HOVER -> hover(slotOf(data));
            case ACTION_UNHOVER -> unhover(slotOf(data));
            case ACTION_BACK -> {
                if (frame.collapse())
                {
                    clearHover();
                    refresh();
                }
            }
            case ACTION_PREV -> turnPage(-1);
            case ACTION_NEXT -> turnPage(1);
            default -> dismiss();
        }

        // EVERY event is answered, including the ones that changed nothing. A Data event the server
        // takes and then says nothing about leaves the client waiting for a page update that never
        // comes, and from there the wheel is on screen and completely inert — which is the failure
        // that reads as "clicking does nothing". Almost every path through this page could reach
        // that state: hovering the gap between slices or a hidden slot, clicking a greyed slice or
        // the empty hub, a page turn or a collapse that moved nothing, and — the common one — a
        // pick whose action left the wheel looking exactly as it did.
        //
        // An empty update is the whole answer. It costs one packet on the events that had nothing
        // to say and it is what the client is waiting for.
        if (!this.answered) sendUpdate(new UICommandBuilder(), null, false);
    }

    /**
     * Takes the wheel down without stranding the client's event channel.
     *
     * <p>Never {@code close()}, which is {@code setPage(Page.None)} and leaves the player's
     * acknowledgement count permanently one too high — after which every click on every page that
     * player opens is dropped until they relog. {@link PageUtil#closeCustomPage} is the whole
     * explanation and the way round it.
     *
     * <p>Guarded on this page still being the open one, so a wheel that has already been replaced
     * cannot dismiss its successor.
     */
    private void dismiss()
    {
        this.answered = true;

        Ref<EntityStore> ref = playerRef.getReference();
        if (ref == null || !ref.isValid()) return;

        Store<EntityStore> store = ref.getStore();
        Player player = store.getComponent(ref, Player.getComponentType());
        if (player == null || player.getPageManager().getCustomPage() != this) return;

        PageUtil.closeCustomPage(player.getPageManager(), ref, store);
    }

    /**
     * A click. Left-clicking a branch fans its children rather than firing; everything else runs
     * its action and then closes or stays up according to the node, which is what separates a cast
     * wheel (fires, then gets out of the way) from a configurator (stays up for the next edit).
     *
     * <p>A RIGHT-click always runs the node's action, branch or not. That is what gives a branch a
     * default: left-click an ability to open its modes, right-click it to just cast the thing. A
     * branch that never defined an action does nothing and — unlike the wheel this replaces — does
     * not dismiss the menu on the way.
     *
     * <p>A DOUBLE left-click on a branch reaches the same default without the mouse leaving the
     * left button: the gesture a configurator wants, where a branch is both a folder of settings
     * and a setting in its own right. It passes {@code secondary = false}, because the second click
     * is still a left click and a node that arms on left must not fire here.
     *
     * <p>A branch in the OUTERMOST ring has nowhere left to fan into, so it is treated as a leaf
     * and a single left-click runs its action. Expanding into a ring that does not exist would make
     * that click do nothing at all, which reads as the wheel having frozen.
     */
    private void pick(RadialContext ctx, int slot, boolean secondary)
    {
        RadialNode node = frame.nodeAt(slot);
        if (node == null) return;

        RadialSlice slice = frame.sliceAt(slot);
        if (!slice.visible() || !slice.interactive()) return;

        if (!secondary && slice.branch() && node.expandsOnClick() && RadialFrame.hasRoomToExpand(slot))
        {
            // The first click of a double still expands, so a branch behaves identically for anyone
            // who never double-clicks — the second click is what changes the outcome.
            if (!isDoubleClick(ctx, slot))
            {
                if (frame.expand(node, slot))
                {
                    clearHover();
                    refresh();
                }
                return;
            }
            lastExpandSlot = -1;
        }

        // Closing BEFORE the action runs: an ability that opens a page of its own would otherwise
        // have this wheel torn down on top of it a moment later.
        boolean shouldClose = node.closeOnSelect(ctx, secondary);
        if (shouldClose) dismiss();

        node.onSelect(ctx, secondary);
        if (listener != null) listener.onPicked(ctx, node, secondary);

        // Re-read after the action so a stance that just moved shows its tick on the new slice.
        if (!shouldClose) refresh();
    }

    /**
     * Whether this left-click on a branch is the second of a pair: same slot, inside
     * {@value #DOUBLE_CLICK_SECONDS} of the last one. Measured in world TICKS rather than wall
     * clock so it moves with the server the page is talking to, and recorded even when the answer
     * is no — that non-match IS the start of the next candidate pair.
     */
    private boolean isDoubleClick(RadialContext ctx, int slot)
    {
        long tick = ctx.tick();
        long window = Math.max(1L, Math.round(DOUBLE_CLICK_SECONDS * ctx.tps()));
        boolean paired = slot == lastExpandSlot && tick - lastExpandTick <= window;
        lastExpandSlot = slot;
        lastExpandTick = tick;
        return paired;
    }

    private void turnPage(int delta)
    {
        frame.turnPage(delta);
        clearHover();
        refresh();
    }

    private void hover(int slot)
    {
        RadialSlice slice = frame.sliceAt(slot);
        if (!slice.visible()) return;

        hoverSlot = slot;
        if (expandOnHover(slot, slice)) return;
        sendReadout();
    }

    /**
     * Crossing a branch fans it open, so the wheel reads as one continuous surface the cursor
     * explores rather than a thing that has to be clicked to be looked inside. The click still
     * works and still means the same thing — this only gets there first.
     *
     * <p>Off unless {@link #hoverExpands} is set. Only a slice with a ring left to fan into
     * expands, and hovering a LEAF leaves an open fan alone rather than collapsing it — the cursor
     * has to cross the inner rings to reach the outer ones, and collapsing on the way past would
     * make the children unreachable.
     *
     * @return true when the expansion moved and a refresh has been sent
     */
    private boolean expandOnHover(int slot, RadialSlice slice)
    {
        if (!expandsOnHover) return false;
        if (!slice.interactive()) return false;

        if (!slice.branch() || !RadialFrame.hasRoomToExpand(slot))
        {
            // A LEAF the cursor has come to rest on. Inside an open fan it changes nothing — the
            // children are leaves and reaching them means crossing them. In the ROOT ring it is the
            // player having left the branch entirely for one of its siblings, which is the one
            // gesture that folds a fan away without a click. Without it, a fan opened by a brush
            // past its parent would sit there over the rest of the wheel for as long as the wheel
            // was up, and the only way out would be the Back button on a surface being explored
            // with the cursor alone.
            if (slot >= RadialFrame.MAX_SLICES || !frame.collapseAll()) return false;

            clearHover();
            hoverSlot = slot;
            refresh();
            return true;
        }

        RadialNode node = frame.nodeAt(slot);
        // Deliberately does NOT clear the hover: the hub should describe the branch the cursor is
        // actually sitting on the moment its children appear.
        if (node == null || !frame.expand(node, slot)) return false;

        refresh();
        return true;
    }

    // ======================== RELEASE-TO-PICK ========================
    /**
     * Runs whatever the cursor is sitting on as though it had been left-clicked, then closes.
     *
     * <p>For a wheel held open under a finger: the gesture is one press, and letting go IS the
     * choice. Nothing about the wheel changes to support it — the same nodes, the same actions, the
     * same hub — so a wheel can be both clicked through and released onto without being told which
     * it is.
     *
     * <p>The one difference from a click is that a BRANCH is run rather than fanned. A release has
     * no follow-up; expanding on it would show the player some children and then take the wheel
     * away, and the branch's own action is what they were pointing at. That is also what makes a
     * parent with sub-options work as a choice in its own right: rest on it and let go to take the
     * parent, cross into the fan and let go there to take a child.
     *
     * <p>Releasing over NOTHING — the hub, the gap between slices, a hidden slot — closes and does
     * nothing else. Letting go somewhere blank is how a player cancels, and a wheel that picked the
     * last thing they happened to touch would make that impossible.
     *
     * @return whether a slice was actually run
     */
    public boolean commitHovered(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store) {
        return commitHovered(ref, store, store);
    }

    /**
     * The same, told where the picked slice's component WRITES should go.
     *
     * <p>A release arrives from inside an interaction's tick, which is inside the store's own
     * processing — so a slice that writes a component has to go through that interaction's command
     * buffer or the store throws and takes the chain down. A click has no such problem and passes
     * the store, which is why the two-argument form above exists and is the common case.
     */
    public boolean commitHovered(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store,
                                 @Nonnull ComponentAccessor<EntityStore> writer)
    {
        int slot = hoverSlot;
        RadialNode node = slot >= 0 ? frame.nodeAt(slot) : null;
        if (node == null)
        {
            dismiss();
            return false;
        }

        RadialSlice slice = frame.sliceAt(slot);
        if (!slice.visible() || !slice.interactive())
        {
            dismiss();
            return false;
        }

        // Closed first, on the same rule pick() follows: an action that opens a page of its own must
        // not have this wheel torn down on top of it a moment later.
        dismiss();

        RadialContext ctx = new RadialContext(ref, store, writer);
        node.onCommit(ctx);
        if (listener != null) listener.onPicked(ctx, node, false);
        return true;
    }

    /**
     * Clears the readout — but only if the slice being left is still the one being shown. The
     * client can deliver {@code MouseExited} for the old slice AFTER {@code MouseEntered} for the
     * new one, and honouring that ordering blindly blanks a readout that had just become correct.
     */
    private void unhover(int slot)
    {
        if (slot != hoverSlot) return;
        clearHover();
        sendReadout();
    }

    private void clearHover() {
        hoverSlot = -1;
    }

    /** Slot parsing that cannot throw: an unparseable payload is a missing slot, not an exception. */
    private static int slotOf(Event data)
    {
        String raw = data.slot;
        if (raw == null || raw.isEmpty()) return -1;

        int value = 0;
        for (int i = 0; i < raw.length(); i++)
        {
            char c = raw.charAt(i);
            if (c < '0' || c > '9') return -1;
            value = value * 10 + (c - '0');
            if (value >= RadialFrame.TOTAL_SLOTS) return -1;
        }
        return value;
    }

    /** Click payload: what happened, and which template slot it happened on. */
    public static final class Event
    {
        public static final BuilderCodec<Event> CODEC = BuilderCodec.builder(Event.class, Event::new)
            .append(new KeyedCodec<>("Action", Codec.STRING), (e, v) -> e.action = v, e -> e.action)
            .add()
            .append(new KeyedCodec<>("Slot", Codec.STRING), (e, v) -> e.slot = v, e -> e.slot)
            .add()
            .build();

        public String action = "";
        public String slot = "";
    }
}
