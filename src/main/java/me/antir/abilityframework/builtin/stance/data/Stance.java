package me.antir.abilityframework.builtin.stance.data;

import com.hypixel.hytale.assetstore.map.DefaultAssetMap;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.asset.type.item.config.Item;
import com.hypixel.hytale.server.core.modules.interaction.interaction.UnarmedInteractions;
import me.antir.abilityframework.data.HeldKeys;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import java.util.Map;

/**
 * One compiled stance: which root interaction each key runs, and what to do about the hand.
 *
 * <p>Immutable, built once per asset load by {@code StanceRegistry}. The override table is an array
 * indexed by {@link InteractionType#ordinal()} rather than a map, because the reconcile walks it per
 * player per change and the ordinal is already a dense index.
 */
public final class Stance
{
    /** What a stance does about a key the HELD ITEM has something to say about. */
    public enum Yield
    {
        /**
         * The hand wins. Yield every key the held item has ANY binding for, authored or inherited
         * from the {@code UnarmedInteractions} sets, and claim only the keys it leaves empty. The
         * default, because a stance must never cost an item its own behaviour: a pickaxe still
         * mines, a block still places, a sword keeps its Ability1 signature, and the stance gets the
         * keys nothing in hand speaks for. The rule is {@link HeldKeys#owns}, shared with every other
         * writer that gives way to the hand; Ability2 and Ability3 always count as empty there.
         *
         * <p>An item that {@linkplain #itemDrivesLoadout drives a loadout of its own} takes the whole
         * hand, including keys it leaves empty. A kit item is the complete answer to its keys, and a
         * stance filling its gaps would make one key mean two different things depending on which
         * stance the player last walked to.
         */
        BOUND,
        /**
         * Yield a key the item AUTHORED, claim everything else, so a stance fills in around a
         * weapon: a sword keeps its own Primary and Secondary and the stance takes the block, the
         * dash and the jumps on the keys it left free.
         *
         * <p>An INHERITED binding does not count. {@code Item.processConfig} merges the
         * {@code UnarmedInteractions} sets into every item's map with {@code putIfAbsent} (the set
         * named by its {@code PlayerAnimationsId}, then {@code "Empty"}), so the merged map answers
         * "yes" for Primary, Use, Pick and Ability3 on literally every item in the game. Read that
         * way the rule would be "a stance never overrides anything", which is why
         * {@link #itemBinds} reproduces that merge rather than asking the merged map a question it
         * cannot answer.
         */
        AUTHORED,
        /**
         * Claim every key in the table whatever is in hand. For a stance that is a condition rather
         * than a posture, where what you happen to be holding is not supposed to matter.
         */
        NEVER,
        /**
         * Stand down entirely the moment anything is in hand. For a stance that is a way of using
         * an EMPTY hand, where filling in around an item would put half a kit on a shovel.
         */
        UNARMED
    }

    public static final Stance[] EMPTY_ARRAY = new Stance[0];

    private final String id;
    private final String display;
    /** Root interaction id per {@link InteractionType#ordinal()}; null for a key this stance leaves alone. */
    private final String[] byType;
    /** Ordinals claimed, as a mask, so "does this stance claim anything at all" is one compare. */
    private final int claimed;
    private final Yield yield;
    /** Bar candidates in preference order; the first one the entity has is entered. Never null. */
    private final String[] bars;
    private final boolean deselect;
    @Nullable
    private final String carrier;
    /** Bar name to carrier item, overriding {@link #carrier} for a focused bar named here. */
    private final Map<String, String> carriers;
    /** The stance a cycle press moves to from here, or null. */
    @Nullable
    private final String next;

    public Stance(String id, String display, String[] byType, int claimed, Yield yield,
                  String[] bars, boolean deselect, @Nullable String carrier,
                  Map<String, String> carriers, @Nullable String next)
    {
        this.id = id;
        this.display = display;
        this.byType = byType;
        this.claimed = claimed;
        this.yield = yield;
        this.bars = bars;
        this.deselect = deselect;
        this.carrier = carrier;
        this.carriers = carriers;
        this.next = next;
    }

    /** A human name for messages and labels; the id when the file names none. */
    public String display() {
        return this.display;
    }

    public String id() {
        return this.id;
    }

    public Yield yield() {
        return this.yield;
    }

    /** The bar candidates this stance focuses on entry, in preference order; may be empty. */
    public String[] bars() {
        return this.bars;
    }

    /** Whether this stance moves loadout focus at all. */
    public boolean movesFocus() {
        return this.bars.length > 0;
    }

    /** Whether {@code name} is one of the bars this stance parks on. */
    public boolean isOwnBar(@Nullable String name)
    {
        if (name == null || name.isEmpty()) return false;
        for (String candidate : this.bars)
        {
            if (candidate.equals(name)) return true;
        }
        return false;
    }

    /** Whether entering clears the entered bar's selection. */
    public boolean deselect() {
        return this.deselect;
    }

    /**
     * The item id this stance dresses the hand as while {@code focusedBar} is active, or null to
     * leave the real hand alone.
     */
    @Nullable
    public String carrierFor(@Nullable String focusedBar)
    {
        if (focusedBar != null && !this.carriers.isEmpty())
        {
            String perBar = this.carriers.get(focusedBar);
            if (perBar != null) return perBar;
        }
        return this.carrier;
    }

    /** Whether this stance dresses the hand at all, which is the gate on the visual system. */
    public boolean dresses() {
        return this.carrier != null || !this.carriers.isEmpty();
    }

    /** The stance a cycle press moves to from here, or null when the chain ends. */
    @Nullable
    public String next() {
        return this.next;
    }

    /** Ordinals this stance names at all, ignoring the hand. */
    public int claimedMask() {
        return this.claimed;
    }

    /**
     * Whether this stance names {@code type} at all, ignoring what is held.
     *
     * <p>The question a HUD asks. Whether the key is claimed RIGHT NOW also depends on the hand and
     * is {@link #rootFor}; a readout that dimmed and undimmed a row as the player swapped items
     * would be reporting the yield rule rather than the stance.
     */
    public boolean claims(@Nonnull InteractionType type) {
        return (this.claimed & (1 << type.ordinal())) != 0;
    }

    /**
     * The root this stance wants on {@code type} given what is held, or null to claim nothing there.
     *
     * <p>This is the whole of the "items still win" rule, in one place, and it is asked per key
     * rather than per stance because {@link Yield#AUTHORED} is a per-key question.
     */
    @Nullable
    public String rootFor(@Nonnull InteractionType type, @Nullable Item held)
    {
        String root = this.byType[type.ordinal()];
        if (root == null) return null;

        switch (this.yield)
        {
            case NEVER:
                return root;
            case UNARMED:
                return held == null ? root : null;
            case AUTHORED:
                return itemBinds(held, type) ? null : root;
            case BOUND:
            default:
                return HeldKeys.owns(held, type) ? null : root;
        }
    }

    /**
     * Whether the held item binds {@code type} ITSELF, as opposed to having inherited a default.
     *
     * <p>Mirrors {@code Item.processConfig}'s merge exactly: the animation set's entry is put first
     * and the {@code "Empty"} set's second, both {@code putIfAbsent}, so a merged value equal to
     * whichever of those would have won is a value the item never authored. Anything else, a
     * weapon's own Primary or a kit item's slot keys, is the item speaking for itself.
     *
     * <p>String equality on the root id rather than identity of the source, deliberately: the merge
     * stores the id, and two items legitimately naming the same root are the same fact here.
     */
    public static boolean itemBinds(@Nullable Item item, @Nonnull InteractionType type)
    {
        if (item == null) return false;

        Map<InteractionType, String> map = item.getInteractions();
        String bound = map != null ? map.get(type) : null;
        if (bound == null) return false;

        DefaultAssetMap<String, UnarmedInteractions> sets = UnarmedInteractions.getAssetMap();
        if (sets == null) return true;

        String animations = item.getPlayerAnimationsId();
        UnarmedInteractions set = animations != null ? sets.getAsset(animations) : null;
        String inherited = set != null ? set.getInteractions().get(type) : null;
        if (inherited == null)
        {
            UnarmedInteractions empty = sets.getAsset(UNARMED_DEFAULTS);
            inherited = empty != null ? empty.getInteractions().get(type) : null;
        }
        return !bound.equals(inherited);
    }

    /** What the engine sends for a bare hand, and the id the default unarmed set hangs off. */
    public static final String UNARMED_DEFAULTS = "Empty";

    /**
     * Whether a held item drives a loadout of its own, in which case a stance must not also move
     * focus. An item that focuses a bar does it through a {@code SwapTo} root, so that binding IS
     * the question, and asking it this way means no project has to hand the framework a list of
     * which of its items are kit items.
     */
    public static boolean itemDrivesLoadout(@Nullable Item held) {
        return itemBinds(held, InteractionType.SwapTo);
    }

    @Override
    public String toString() {
        return "Stance{" + this.id + "}";
    }
}
