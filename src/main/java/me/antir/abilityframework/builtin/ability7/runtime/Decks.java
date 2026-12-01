package me.antir.abilityframework.builtin.ability7.runtime;

import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.compile.CompiledAbility;
import me.antir.abilityframework.builtin.ability7.compile.CompiledMove;
import me.antir.abilityframework.builtin.ability7.compile.Tokens;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Decks: a {@code Chain} whose steps are the player's own cards, and the ability's press patterns
 * ({@code Specials}). A card is an ability; its move ({@code Chain.Move}, else its first) is both the swing
 * the client plays at the release and the cast the server runs in its place, at the card's own level.
 *
 * <p>{@link #cards} and {@link #specials} are the one reading of what a player plays. The binder builds the
 * client's chain from them and the server resolves the client's pick against them, so a step index or a
 * pattern slot means the same card on both sides.
 *
 * <p><b>Storage.</b> Everything is in {@code AbilitySet.Instance.decks} (saved): deck name to card ids by slot,
 * and {@link #SPECIALS} to patterns saved as {@code "L L H=Card"}. With {@code DecksPerMode} every key is
 * prefixed by a mode's name ({@code Balanced.Light}), and the CHOSEN mode is the one played.
 */
public final class Decks
{
    /** The deck key the specials are saved under. */
    public static final String SPECIALS = "Specials";

    private Decks() {}

    /** One playable card: the card ability's slot in the set (-1 when there is no set), its ability and its move. */
    public record Card(int slot, CompiledAbility ability, CompiledMove move) {}

    /** Whose decks a chain is built from, and when (press patterns lapse): a player at bind time. */
    public record Owner(AbilitySet set, AbilitySet.Instance instance, long now, int tps) {}

    /** A playable special: its slot, its pattern and its card. */
    public record SpecialCard(int slot, CompiledMove.Special special, Card card) {}

    // ======================== KEYS ========================
    /** The mode whose decks play: the chosen one, or null when the ability keeps one set of decks. */
    @Nullable
    public static String playedMode(@Nullable AbilitySet.Instance owner)
    {
        CompiledAbility ab = owner != null ? owner.resolved : null;
        if (ab == null || !ab.decksPerMode || ab.modes == null) return null;
        int chosen = ab.modes.chosen(owner.vars);
        return chosen >= 0 && chosen < ab.modes.names.length ? ab.modes.names[chosen] : null;
    }

    /** The saved key of deck {@code name} in {@code mode} (null = no modes). */
    public static String key(@Nullable String mode, String name) {
        return mode != null ? mode + "." + name : name;
    }

    // ======================== DECKS ========================
    /** The deck's card ids by slot in the played mode: the player's own, else the chain's Default; sized to the deck. */
    public static String[] ids(@Nullable AbilitySet.Instance owner, CompiledMove.Chain chain) {
        return ids(owner, playedMode(owner), chain);
    }

    /** As above, for the decks of {@code mode} (a page editing a stance that is not the one chosen). */
    public static String[] ids(@Nullable AbilitySet.Instance owner, @Nullable String mode, CompiledMove.Chain chain)
    {
        String[] saved = owner != null ? owner.decks.get(key(mode, chain.deck())) : null;
        String[] out = Arrays.copyOf(saved != null ? saved : chain.defaults(), chain.size());
        for (int i = 0; i < out.length; i++)
        {
            if (out[i] == null) out[i] = "";
        }
        return out;
    }

    /** How many of {@code size} slots are usable: the owning ability's {@code open} var, clamped; all of them without one. */
    public static int open(@Nullable AbilitySet.Instance owner, @Nullable String var, int size)
    {
        if (var == null || owner == null || owner.resolved == null) return size;
        int slot = owner.resolved.varSlots.getInt(var);
        if (slot < 0 || slot >= owner.vars.length) return size;
        return Math.max(0, Math.min(size, Math.round(owner.vars[slot])));
    }

    /**
     * The cards a deck plays, in slot order, from its open slots, skipping empty slots and anything that is not
     * a playable card. With a set, a card must be learned and baked (owning the card is what lets it be
     * played); without one (the startup pass) the defaults are taken as they are.
     */
    public static List<Card> cards(@Nullable AbilitySet set, @Nullable AbilitySet.Instance owner, CompiledMove.Chain chain)
    {
        List<Card> out = new ArrayList<>();
        if (!chain.isDeck()) return out;
        String[] ids = ids(owner, chain);
        int open = open(owner, chain.open(), ids.length);
        for (int i = 0; i < open; i++)
        {
            Card card = card(set, ids[i], chain.cardMove());
            if (card != null) out.add(card);
        }
        return out;
    }

    /** Whether the move is offered at all for this player: a {@code Required} deck chain needs a playable card. */
    public static boolean offered(@Nullable AbilitySet set, @Nullable AbilitySet.Instance owner, CompiledMove move)
    {
        CompiledMove.Chain c = move.chain;
        return c == null || !c.isDeck() || !c.required() || !cards(set, owner, c).isEmpty();
    }

    /**
     * The move a card plays: the one named {@code name}, else its first. Only an instant move can be a card:
     * the client plays nothing for it but its activation, and a card playing a deck would recurse.
     */
    @Nullable
    public static CompiledMove playMove(CompiledAbility card, String name)
    {
        int index = card.moveIndex(name);
        CompiledMove move = index >= 0 ? card.moves[index] : card.moves.length > 0 ? card.moves[0] : null;
        if (move == null || move.hasCharge() || move.isSustained() || hasChain(move)) return null;
        return move;
    }

    // ======================== OPTIONAL CHARGE ========================
    /**
     * Whether the move charges for this player: always, unless {@code Charge.Optional} and none of its stages'
     * decks holds a playable card, in which case it is an instant move (a tap plays at the press, no wait).
     */
    public static boolean charges(@Nullable AbilitySet set, @Nullable AbilitySet.Instance owner, CompiledMove move)
    {
        if (!move.hasCharge()) return false;
        if (!move.chargeOptional) return true;
        for (CompiledMove.Stage s : move.stages)
        {
            if (s.chain() != null && s.chain().isDeck() && !cards(set, owner, s.chain()).isEmpty()) return true;
        }
        return false;
    }

    // ======================== SPECIALS (press patterns) ========================
    /** The pattern slots of {@code mode}: the player's own, else the Default; null = empty slot. */
    public static CompiledMove.Special[] slots(@Nullable AbilitySet.Instance owner, @Nullable String mode, CompiledMove.Specials specials)
    {
        CompiledMove.Special[] out = new CompiledMove.Special[specials.size()];
        String[] saved = owner != null ? owner.decks.get(key(mode, SPECIALS)) : null;
        if (saved != null)
        {
            for (int i = 0; i < out.length && i < saved.length; i++) out[i] = CompiledMove.Special.load(saved[i]);
        }
        else System.arraycopy(specials.defaults(), 0, out, 0, Math.min(out.length, specials.defaults().length));
        return out;
    }

    /** Saves the pattern slots of {@code mode}. */
    public static void saveSlots(AbilitySet.Instance owner, @Nullable String mode, CompiledMove.Special[] slots)
    {
        String[] saved = new String[slots.length];
        for (int i = 0; i < slots.length; i++) saved[i] = slots[i] != null ? slots[i].save() : "";
        owner.decks.put(key(mode, SPECIALS), saved);
    }

    /** The specials that can play in the played mode: an open, filled, legal slot whose card is owned and is a card. */
    public static List<SpecialCard> specials(@Nullable AbilitySet set, @Nullable AbilitySet.Instance owner)
    {
        List<SpecialCard> out = new ArrayList<>();
        CompiledMove.Specials specials = owner != null && owner.resolved != null ? owner.resolved.specials : null;
        if (specials == null) return out;
        CompiledMove.Special[] slots = slots(owner, playedMode(owner), specials);
        int open = open(owner, specials.open(), slots.length);
        for (int i = 0; i < open; i++)
        {
            CompiledMove.Special sp = slots[i];
            if (sp == null || !Tokens.legal(sp.keys(), specials.minKeys())) continue;
            Card card = card(set, sp.card(), specials.cardMove());
            if (card != null) out.add(new SpecialCard(i, sp, card));
        }
        return out;
    }

    /**
     * The special a press leaving {@code token} completes right now, or null: the presses still counting (each
     * within {@code Within} of the one before) followed by this one end in its keys. The longest pattern wins,
     * then the first slot.
     */
    @Nullable
    public static SpecialCard match(@Nullable AbilitySet set, AbilitySet.Instance owner, byte token, long now, int tps)
    {
        if (token == Tokens.NONE || owner.resolved == null || owner.resolved.specials == null) return null;
        int live = livePresses(owner, now, tps);
        SpecialCard best = null;
        for (SpecialCard s : specials(set, owner))
        {
            byte[] keys = s.special().keys();
            int n = keys.length;
            if (n - 1 > live || keys[n - 1] != token) continue;
            boolean ok = true;
            for (int i = 0; i < n - 1 && ok; i++) ok = owner.presses[live - (n - 1) + i] == keys[i];
            if (ok && (best == null || n > best.special().keys().length)) best = s;
        }
        return best;
    }

    /**
     * Remembers a token for the patterns: a press's own, a special's {@code C<slot>} in place of the press that
     * played it, or one an op leaves ({@code P} on a parry). Presses older than {@code Within} are forgotten first.
     */
    public static void press(AbilitySet.Instance owner, byte token, long now, int tps)
    {
        if (token == Tokens.NONE || owner.resolved == null || owner.resolved.specials == null) return;
        int live = livePresses(owner, now, tps);
        if (live == owner.presses.length)
        {
            System.arraycopy(owner.presses, 1, owner.presses, 0, live - 1);
            live--;
        }
        owner.presses[live] = token;
        owner.pressCount = live + 1;
        owner.pressTick = now;
    }

    /** The tick the remembered presses stop counting, or {@link Long#MAX_VALUE} when there are none. */
    public static long pressesLapse(AbilitySet.Instance owner, int tps)
    {
        if (owner.resolved == null || owner.resolved.specials == null || owner.pressCount == 0) return Long.MAX_VALUE;
        return owner.pressTick + Math.round(owner.resolved.specials.within() * tps) + 1;
    }

    private static int livePresses(AbilitySet.Instance owner, long now, int tps)
    {
        if (owner.pressCount == 0 || owner.resolved == null || owner.resolved.specials == null) return 0;
        return now - owner.pressTick > Math.round(owner.resolved.specials.within() * tps) ? 0 : owner.pressCount;
    }

    // ======================== CARDS ========================
    /** One card by id, as {@link #cards} reads it; null when it cannot play. */
    @Nullable
    public static Card card(@Nullable AbilitySet set, String id, String cardMove)
    {
        if (id.isEmpty()) return null;
        int slot = -1;
        CompiledAbility ab;
        if (set != null)
        {
            slot = set.slotOf(id);
            if (slot < 0) return null;
            ab = set.get(slot).resolved;
        }
        else ab = Ability7.definitions().ability(id);
        if (ab == null) return null;
        CompiledMove move = playMove(ab, cardMove);
        return move != null ? new Card(slot, ab, move) : null;
    }

    /** The decks an ability's moves declare (a Chain's Deck), by name, in file order. */
    public static Map<String, CompiledMove.Chain> declared(CompiledAbility ab)
    {
        Map<String, CompiledMove.Chain> out = new LinkedHashMap<>();
        for (CompiledMove m : ab.moves)
        {
            if (m.chain != null && m.chain.isDeck()) out.putIfAbsent(m.chain.deck(), m.chain);
            for (CompiledMove.Stage s : m.stages)
            {
                if (s.chain() != null && s.chain().isDeck()) out.putIfAbsent(s.chain().deck(), s.chain());
            }
        }
        return out;
    }

    /** What the client plays for a card: its move's activation look. */
    public static CompiledMove.ChainStep look(CompiledMove card) {
        return new CompiledMove.ChainStep(card.activateAnimation, card.activateSound, card.activateCamera, card.activateRunTime, card.activateMoveSpeed);
    }

    private static boolean hasChain(CompiledMove move)
    {
        if (move.chain != null) return true;
        for (CompiledMove.Stage s : move.stages)
        {
            if (s.chain() != null) return true;
        }
        return false;
    }
}
