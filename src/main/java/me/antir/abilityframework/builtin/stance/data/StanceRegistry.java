package me.antir.abilityframework.builtin.stance.data;

import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.protocol.InteractionType;
import me.antir.abilityframework.builtin.stance.StanceModule;
import me.antir.abilityframework.data.asset.Bson;
import org.bson.BsonDocument;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * The published table of stances, by id.
 *
 * <p>Installed wholesale: a reader sees either the whole old table or the whole new one, published
 * behind one volatile reference, because a reload runs on the asset thread and every reader is on a
 * world thread.
 *
 * <h2>Two derived sets, and they are what replaced a hardcoded guard</h2>
 * Before this, the system writing the engine's {@code Interactions} component decided which rows
 * were its own by asking whether the id started with a project prefix, against a hardcoded list of
 * which keys it might ever have written. Both are derived here instead:
 *
 * <ul>
 *   <li>{@link #claimedMask()} is every key ANY stance names, which is the set the reconcile has to
 *       consider at all.</li>
 *   <li>{@link #owns} is every root id any stance names, which is what makes clearing safe: a row
 *       left by some other system is never touched, because no stance declares it.</li>
 * </ul>
 *
 * <p>Deriving them is not tidiness. It means the answer cannot drift from the content, and it means
 * a stale row left by a stance that has since been edited away is still recognised and cleared
 * rather than lingering on a player who logged out in it.
 */
public final class StanceRegistry
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    private static volatile Map<String, Stance> byId = Map.of();
    private static volatile int claimedMask;
    private static volatile Set<String> ownedRoots = Set.of();

    private static final BooleanSupplier ALWAYS = () -> true;
    private static volatile BooleanSupplier gate = ALWAYS;

    private StanceRegistry() {}

    /** Replaces the whole table. Load time only. */
    public static void install(Collection<InteractionStanceAsset> assets)
    {
        Map<String, Stance> compiled = new HashMap<>();
        Set<String> roots = new HashSet<>();
        List<String> errors = new ArrayList<>();
        int mask = 0;
        int failed = 0;

        for (InteractionStanceAsset asset : assets)
        {
            if (asset == null || asset.getId() == null || asset.getId().isEmpty() || asset.isAbstract()) continue;

            errors.clear();
            Stance stance = compile(asset, roots, errors);
            if (!errors.isEmpty())
            {
                failed++;
                for (String error : errors)
                    LOGGER.atWarning().log("stance '%s': %s", asset.getId(), error);
            }
            if (stance == null) continue;

            compiled.put(stance.id(), stance);
            mask |= stance.claimedMask();
        }

        // Successors are checked after every file is in, because Next names a stance that may live
        // in another file and in another pack. A dangling name is a cycle press that goes nowhere,
        // which looks exactly like a key that is not bound.
        for (Stance stance : compiled.values())
        {
            String next = stance.next();
            if (next != null && !compiled.containsKey(next))
                LOGGER.atWarning().log("stance '%s' names Next '%s', which no stance declares", stance.id(), next);
        }

        byId = Map.copyOf(compiled);
        claimedMask = mask;
        ownedRoots = Set.copyOf(roots);
        LOGGER.atInfo().log("stance: compiled %d stances over %d keys (%d had errors)",
            compiled.size(), Integer.bitCount(mask), failed);
    }

    /**
     * Switches the whole stance layer off, for a project that wants its abilities reached some other
     * way — a held kit item, a menu — and does not want a second bare-handed route to the same keys.
     *
     * <p>It is a SUPPLIER rather than a boolean because the answer is usually a server setting that
     * can change while people are online, and a pushed flag is one that somebody eventually forgets
     * to push. Read on every lookup; the cost is a field read.
     *
     * <p>Installed once at plugin setup. Passing null restores the default, which is on.
     */
    public static void setGate(@Nullable BooleanSupplier check) {
        gate = check != null ? check : ALWAYS;
    }

    /** Whether the stance layer is switched on at all. */
    public static boolean enabled() {
        return gate.getAsBoolean();
    }

    /**
     * The stance with this id, or null. An empty or absent id is always null, never a default.
     *
     * <p>Answers null for EVERY id while {@link #setGate the gate} is closed, and that one line is
     * the whole of switching stances off — because every way into a stance already has to handle an
     * id that names nothing. {@code StanceApi.set} refuses it, {@code cycle} finds no successor,
     * {@code SetStanceInteraction} declines, {@code /stance} says the name is unknown, and
     * {@code InteractionStance.resolved} returns null so the reconcile clears the override rows off
     * anyone who was standing in one. No new branch anywhere, and nothing can enter through a path
     * that was forgotten.
     *
     * <p>{@link #claimedMask()} and {@link #owns} are deliberately NOT gated: they are what the
     * reconcile clears BY, so gating them would strand the rows a suspended stance had already
     * written and leave the keys bound with nothing left that recognised them as ours.
     *
     * <p>One known edge, and it is cosmetic: {@code Reconcile}'s leave path looks a stance up to hand
     * back the bar it displaced, so a player standing in a bar-parking stance at the moment the gate
     * closes keeps that bar focused instead of the one they had before. Harmless, because a project
     * that closes the gate is handing them an item that sets focus itself.
     */
    @Nullable
    public static Stance of(@Nullable String id)
    {
        if (id == null || id.isEmpty()) return null;
        if (!gate.getAsBoolean()) return null;
        return byId.get(id);
    }

    /** Every key any stance names, as an ordinal mask. Zero for a project that ships no stances. */
    public static int claimedMask() {
        return claimedMask;
    }

    /** Whether any stance declares this root id, which is what makes it ours to clear. */
    public static boolean owns(@Nullable String rootId) {
        return rootId != null && ownedRoots.contains(rootId);
    }

    /** Whether anything is declared at all. The cheapest gate on the whole mechanism. */
    public static boolean any() {
        return claimedMask != 0;
    }

    public static Set<String> ids() {
        return byId.keySet();
    }

    /**
     * Compiles one stance document.
     *
     * @param roots  collects every root id named, for {@link #owns}
     * @param errors collects load diagnostics
     * @return the stance, or null when it would change nothing at all
     */
    @Nullable
    private static Stance compile(InteractionStanceAsset asset, Set<String> roots, List<String> errors)
    {
        String[] byType = new String[InteractionType.VALUES.length];
        int claimed = 0;

        BsonDocument table = asset.interactions();
        if (table != null)
        {
            for (String key : table.keySet())
            {
                if (Bson.isComment(key)) continue;

                InteractionType type = typeOf(key);
                if (type == null)
                {
                    errors.add("'" + key + "' under Interactions is not an InteractionType");
                    continue;
                }

                String root = Bson.asString(table.get(key));
                if (root == null || root.isEmpty())
                {
                    errors.add("names no root interaction for '" + key + "'");
                    continue;
                }

                byType[type.ordinal()] = root;
                claimed |= 1 << type.ordinal();
                roots.add(root);

                // A key outside the host latch's whitelist is not merely unlatched, it is permanently
                // dead for any interaction that latch guards: the press gate compares a binding that
                // was never observed against the live root id, disagrees, and takes the silent dead
                // end on every press. Said here because the symptom is one key doing nothing, ever,
                // with no log. A host that installed no watched-key list claims every key and so
                // never trips this.
                if (!watched(type))
                {
                    errors.add("claims '" + type.name() + "', which the host's input latch does not watch;"
                        + " an interaction it guards will refuse every press silently. Add the key to the"
                        + " watched list or point it at a root the latch does not guard");
                }
            }
        }

        // An empty table is legitimate: entering such a stance still CLEARS every row another stance
        // installed, which is exactly what a resting stop on the ring is for. It only decides nothing
        // when it also focuses no bar, dresses no carrier and leads nowhere.
        if (claimed == 0 && asset.bars().isEmpty() && asset.carrier() == null && asset.carriers() == null
            && (asset.next() == null || asset.next().isEmpty()))
        {
            errors.add("claims no key, focuses no bar, dresses no carrier and names no Next, so entering it would change nothing");
            return null;
        }

        Stance.Yield yield = Stance.Yield.BOUND;
        String authoredYield = asset.yield();
        if (authoredYield != null && !authoredYield.isEmpty())
        {
            Stance.Yield found = null;
            for (Stance.Yield candidate : Stance.Yield.values())
            {
                if (candidate.name().equalsIgnoreCase(authoredYield)) found = candidate;
            }
            if (found == null) errors.add(Bson.badWord(authoredYield, "yield rule", "Bound", "Authored", "Never", "Unarmed"));
            else yield = found;
        }

        List<String> bars = asset.bars();
        if (bars.isEmpty() && asset.deselect())
            errors.add("declares Deselect but no Bar to deselect, so it decides nothing");

        Map<String, String> carriers = new HashMap<>();
        BsonDocument perBar = asset.carriers();
        if (perBar != null)
        {
            for (String key : perBar.keySet())
            {
                if (Bson.isComment(key)) continue;

                String item = Bson.asString(perBar.get(key));
                if (item == null || item.isEmpty())
                {
                    errors.add("names no carrier item for bar '" + key + "'");
                    continue;
                }
                carriers.put(key, item);
            }
        }

        String display = asset.display();
        return new Stance(asset.getId(), display != null && !display.isEmpty() ? display : asset.getId(),
            byType, claimed, yield, bars.toArray(new String[0]),
            asset.deselect(), asset.carrier(), Map.copyOf(carriers), asset.next());
    }

    /**
     * Resolves an {@code InteractionType} by name, case-insensitively.
     *
     * <p>Hand-rolled rather than {@code Bson.enumOf}, because the key here is a MAP KEY rather than
     * a field value and there is no document to read it out of.
     */
    @Nullable
    private static InteractionType typeOf(String name)
    {
        for (InteractionType type : InteractionType.VALUES)
        {
            if (type.name().equalsIgnoreCase(name)) return type;
        }
        return null;
    }

    private static boolean watched(InteractionType type)
    {
        for (InteractionType candidate : StanceModule.watchedKeys())
        {
            if (candidate == type) return true;
        }
        return false;
    }
}
