package me.antir.abilityframework.builtin.ability7.shell;

import com.hypixel.hytale.protocol.InteractionType;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.compile.CompiledAbility;
import me.antir.abilityframework.builtin.ability7.compile.CompiledMove;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Which ability a key reaches, and with which moves. Per key the binder is handed candidates in priority
 * order and the first one offering a move there (a move whose synced {@code When} holds) takes the key, so
 * a deck gated on a mode var gives the key back the moment the mode is off.
 *
 * <p><b>Who may claim:</b> equipped abilities, and {@code Innate} ones (bound while learned, without a
 * loadout slot: a combat deck beside a full loadout of techniques).
 *
 * <p><b>Focus</b> ({@code FocusKeys}, the default): the slot keys ({@code SlotKeys}: Ability1-3 and Use)
 * belong to the loadout. Slot key n presses the {@code Use} moves of the ability in loadout slot n (and any
 * move it binds to that key itself), and focuses that ability; every other key (Primary, Secondary, Pick,
 * Ability4, Dodge) runs the focused
 * ability's moves first. So a technique of several abilities, each with moves on the mouse, works as one
 * kit: the slot key picks which one the mouse addresses. A key the focused ability does not offer falls
 * only to innate abilities, never to another equipped one: a move not yet charged or unlocked must not
 * fire a different ability's move, and an ability that has been put down holds no key at all.
 *
 * <p>An innate ability may take a slot key ahead of the loadout only with a move there whose
 * {@code When} has a synced condition that holds: a combat deck's {@code "CombatKeys > 0"} takes
 * Ability1 in combat mode and hands it back outside it, and an unconditional move never steals it. The
 * FOCUSED ability may borrow another slot's key the same way, ahead of everything: a move on
 * {@code "Input": "Ability3", "When": "Active(...)"} takes Ability3 from the ability in slot 3 only while
 * its condition holds.
 *
 * <p>An ability whose moves are all on its slot key (a clap, a toggle) never takes the focus: pressing
 * it casts and leaves the mouse where it was, as gen-4's transient selection handed it back after the
 * cast. One whose other moves all ride a slot key cast ({@link #lendsFocus}) is focused only while that cast runs. A
 * tap of the focused slot key puts it down (the mouse keys go back to innate abilities and the held item) on its
 * release, or once the tap window closes when the key offers a {@code Taps: 2} move (a Maximum arm, which the next
 * tap may be); a hold (a chant) or a cast of that ability still running keeps it focused.
 *
 * <p>A slot key whose move CHARGES (a chant) shows the charge only once held for {@code SlotHoldSeconds}: a tap selects or
 * puts down and casts nothing (no chant, no cooldown). The hold is taken out of the first stage, so the charge is no
 * longer. A move that does not charge (a channel) presses at once. Either way, a hold whose press is what focused the
 * ability hands the focus back when the ability's casts end (a channel let go).
 *
 * <p><b>Owner</b> ({@code FocusKeys: false}): the last equipped (or innate) ability claiming a key first.
 */
public final class KeyRouting
{
    private KeyRouting() {}

    /**
     * One candidate for a key: the ability (instance slot), its moves there most specific first, and
     * whether it is the loadout slot's own ability on its slot key (the press focuses it even when
     * nothing is offered).
     */
    public record Route(int slot, List<CompiledMove> moves, boolean focus) {}

    public static boolean focusMode() {
        return Ability7.config().focusKeys();
    }

    /** The loadout slot a key presses (its place in the config's {@code SlotKeys}: Ability1-3, Use by default), else -1. */
    public static int slotIndex(@Nullable InteractionType key)
    {
        if (key == null) return -1;
        InteractionType[] keys = Ability7.config().slotKeys();
        for (int i = 0; i < keys.length; i++)
        {
            if (keys[i] == key) return i;
        }
        return -1;
    }

    /** The key pressing slot {@code loadoutSlot} of the active bar, or null past the last slot key. */
    @Nullable
    public static InteractionType slotKey(int loadoutSlot)
    {
        InteractionType[] keys = Ability7.config().slotKeys();
        return loadoutSlot >= 0 && loadoutSlot < keys.length ? keys[loadoutSlot] : null;
    }

    /** How many slots of a bar the slot keys reach. */
    public static int slotKeyCount() {
        return Math.min(Ability7.config().slotKeys().length, Ability7.config().loadoutSize());
    }

    /** A move on the slot key itself: {@code Use}, or an explicit slot key. */
    public static boolean onSlotKey(CompiledMove m) {
        return m.input == InteractionType.Use || slotIndex(m.input) >= 0;
    }

    /** Whether focusing this ability changes anything: it has moves on keys other than its slot key. */
    public static boolean focusable(@Nullable CompiledAbility ab)
    {
        if (ab == null) return false;
        for (CompiledMove m : ab.moves)
        {
            if (m.input != null && !onSlotKey(m)) return true;
        }
        return false;
    }

    /**
     * Whether the ability only ever LENDS the focus: it has moves on other keys, but every one of them is gated on one
     * of its slot key moves running ({@code "When": "Active(Focus) && ..."}), so between casts there is nothing for
     * the mouse to reach. Its slot key focuses it while it has a cast running and hands the focus back after, a tap
     * included (Reverse Technique: the mode step and the wheel ride the channel).
     */
    public static boolean lendsFocus(@Nullable CompiledAbility ab)
    {
        if (ab == null) return false;
        boolean other = false;
        for (CompiledMove m : ab.moves)
        {
            if (m.input == null || onSlotKey(m)) continue;
            if (!ridesSlotMove(ab, m)) return false;
            other = true;
        }
        return other;
    }

    /** Whether one of {@code m}'s top-level conditions is {@code Active(X)} for a slot key move X of the same ability. */
    private static boolean ridesSlotMove(CompiledAbility ab, CompiledMove m)
    {
        for (String atom : m.whenAtoms)
        {
            for (CompiledMove s : ab.moves)
            {
                if (s.input != null && onSlotKey(s) && atom.equals("Active(" + s.name + ")")) return true;
            }
        }
        return false;
    }

    /**
     * Whether pressing {@code key} reaches move {@code m} of the ability in instance slot {@code slot}: the
     * move's own key, or (focus) the slot key of the loadout slot the ability sits in.
     */
    public static boolean claims(AbilitySet set, int slot, CompiledMove m, InteractionType key)
    {
        int k = slotIndex(key);
        // Use as a slot key belongs to that slot's ability alone, like any other slot key.
        if (m.input == key && (k < 0 || key != InteractionType.Use || !focusMode())) return true;
        if (!focusMode() || m.input != InteractionType.Use || k < 0) return false;
        String[] l = set.loadout(Ability7.config().loadoutTotal());
        int at = set.activeSlot(k);
        return k < slotKeyCount() && at < l.length && slot < set.count() && set.get(slot).id.equals(l[at]);
    }

    /** The instance slot of the ability in slot {@code k} of the ACTIVE bar, or -1. */
    public static int instanceAt(AbilitySet set, int k)
    {
        String[] l = set.loadout(Ability7.config().loadoutTotal());
        if (k < 0 || k >= slotKeyCount()) return -1;
        int at = set.activeSlot(k);
        if (at >= l.length || l[at] == null || l[at].isEmpty()) return -1;
        int slot = set.slotOf(l[at]);
        return slot >= 0 && set.get(slot).equipped && set.get(slot).resolved != null ? slot : -1;
    }

    /** The instance slot the non-slot keys run first, or -1 (validated: a focus on an emptied slot is dropped). */
    public static int focused(AbilitySet set)
    {
        if (set.focus < 0) return -1;
        int slot = instanceAt(set, set.focus);
        if (slot < 0 || !focusable(set.get(slot).resolved))
        {
            set.focus = -1;
            return -1;
        }
        return slot;
    }

    /** Equipped, or innate and learned: its moves may claim keys. */
    private static boolean claimant(AbilitySet.Instance inst) {
        return inst.resolved != null && (inst.equipped || inst.resolved.innate);
    }

    /**
     * Every bindable key's candidates, highest priority first. Double taps are left out, as
     * {@link ShellPrewarm#keys} does, since they are reached through the plain move's press.
     */
    public static Map<InteractionType, List<Route>> routes(AbilitySet set)
    {
        Map<InteractionType, List<Route>> out = new EnumMap<>(InteractionType.class);
        boolean focus = focusMode();
        int focused = focus ? focused(set) : -1;

        // Other keys (every key, without focus): the focused ability first, then the latest claimant.
        if (focused >= 0) otherKeys(set.get(focused), focused, out, true);
        for (int s = set.count() - 1; s >= 0; s--)
        {
            AbilitySet.Instance inst = set.get(s);
            if (s == focused || !claimant(inst)) continue;
            // An unfocused loadout ability claims no key: putting it down releases its moves, so a mouse key
            // goes to an innate ability, the stance or the held item instead. Asked of every equipped ability,
            // not only those with a slot-key move, because a mouse-only one (a bolt on Primary) is focused by
            // its slot key all the same and would otherwise keep Primary after being put down.
            if (focus && !inst.resolved.innate) continue;
            otherKeys(inst, s, out, focus);
        }
        if (!focus) return out;

        // Slot keys: an innate claimer whose move there is gated on a synced condition, then the loadout's own.
        int size = slotKeyCount();
        for (int k = 0; k < size; k++)
        {
            InteractionType key = slotKey(k);
            List<Route> candidates = new ArrayList<>();
            // The focused ability borrows another slot's key first, with a move on that explicit key gated by a synced
            // condition (a hold-still while its charge runs), and gives it back the moment the condition lapses.
            if (focused >= 0 && instanceAt(set, k) != focused)
            {
                List<CompiledMove> borrowed = gatedOn(set.get(focused).resolved, key);
                if (!borrowed.isEmpty()) candidates.add(new Route(focused, borrowed, false));
            }
            for (int s = set.count() - 1; s >= 0; s--)
            {
                AbilitySet.Instance inst = set.get(s);
                if (inst.resolved == null || !inst.resolved.innate) continue;
                List<CompiledMove> gated = gatedOn(inst.resolved, key);
                if (!gated.isEmpty()) candidates.add(new Route(s, gated, false));
            }
            int s = instanceAt(set, k);
            if (s >= 0)
            {
                List<CompiledMove> moves = new ArrayList<>();
                for (CompiledMove m : set.get(s).resolved.moves)
                {
                    if (m.taps <= 1 && (m.input == InteractionType.Use || m.input == key)) moves.add(m);
                }
                moves.sort((a, b) -> Integer.compare(b.specificity(), a.specificity()));
                candidates.add(new Route(s, moves, true));
            }
            if (candidates.isEmpty()) out.remove(key);
            else out.put(key, candidates);
        }
        return out;
    }

    /** The ability's moves on exactly {@code key} whose condition the binder decides, most specific first. */
    private static List<CompiledMove> gatedOn(CompiledAbility ab, InteractionType key)
    {
        List<CompiledMove> gated = new ArrayList<>();
        for (CompiledMove m : ab.moves)
        {
            if (m.taps <= 1 && m.input == key && synced(m)) gated.add(m);
        }
        gated.sort((a, b) -> Integer.compare(b.specificity(), a.specificity()));
        return gated;
    }

    /** Whether the move's condition has a part the binder decides (tier 1): it can give a key back. */
    private static boolean synced(CompiledMove m)
    {
        for (int t : m.whenTiers)
        {
            if (t == 1) return true;
        }
        return false;
    }

    /** @param focus slot keys and Use are the loadout's, so they are skipped here */
    private static void otherKeys(AbilitySet.Instance inst, int slot, Map<InteractionType, List<Route>> out, boolean focus)
    {
        for (Map.Entry<InteractionType, List<CompiledMove>> e : ShellPrewarm.keys(inst.resolved).entrySet())
        {
            if (focus && onSlotKey(e.getValue().get(0))) continue;
            out.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(new Route(slot, e.getValue(), false));
        }
    }

    /** Whether an ability has a double tap on the key a move list is pressed with (its declared key). */
    static boolean hasDoubleTap(CompiledAbility ab, List<CompiledMove> moves)
    {
        if (moves.isEmpty()) return false;
        for (CompiledMove m : ab.moves)
        {
            if (m.taps > 1 && moves.get(0).input == m.input) return true;
        }
        return false;
    }
}
