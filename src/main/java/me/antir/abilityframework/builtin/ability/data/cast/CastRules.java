package me.antir.abilityframework.builtin.ability.data.cast;

import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import it.unimi.dsi.fastutil.ints.IntSet;
import me.antir.abilityframework.builtin.ability.data.cooldown.CooldownKeys;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.FieldPath;
import me.antir.abilityframework.data.Tags;
import me.antir.abilityframework.data.asset.Bson;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.List;

/**
 * What an ability does to, and suffers from, the casts the same body already has running.
 *
 * <pre>
 * // Arcane_Block.json, file level, inherited by every move
 * "Rules": {
 *   "Interrupting": [ "arcane.type.combat" ],   // raising the guard cuts whatever combat move is running
 *   "Blocking":     [ "arcane.type.melee" ]     // and the combo cannot be started while it holds
 * }
 *
 * // Arcane_Dodge.json, answering that from the other side
 * "Rules": { "InterruptedBy": { "Except": [ "arcane.type.guard" ] } }   // a guard does not cancel a roll
 *
 * // by name instead of by tag, when one ability is the whole of what is meant
 * "Rules": { "Blocking": { "Abilities": [ "Combat_Combo" ] } }
 * </pre>
 *
 * <table>
 *   <tr><th>Key</th><th>Asked of</th><th>Means</th></tr>
 *   <tr><td>{@code Interrupting}</td><td>the cast STARTING</td><td>running casts it ends</td></tr>
 *   <tr><td>{@code InterruptedBy}</td><td>the cast RUNNING</td><td>starters that may end it</td></tr>
 *   <tr><td>{@code Blocking}</td><td>the cast RUNNING</td><td>starters it refuses</td></tr>
 *   <tr><td>{@code BlockedBy}</td><td>the cast STARTING</td><td>running casts that refuse it</td></tr>
 * </table>
 *
 * <ul>
 * <li>Every rule is empty by default (the reverse of the engine's
 *     {@code DEFAULT_INTERACTION_BLOCKED_BY}); either half of a pair alone is enough.</li>
 * <li>{@code Except} on a starter-side rule narrows that rule's claim. On a running-side rule it is
 *     an absolute veto checked before any claim, including a starter's {@code Interrupting}. (The
 *     engine's {@code InterruptedByBypass} only applies when {@code InterruptedBy} matched.)</li>
 * <li>Interrupt beats block: a running cast is asked about being cut first, or a blocking swing would
 *     refuse the guard meant to cut it. Same order as {@code InteractionManager.applyRules}.</li>
 * <li>The verdict covers all running casts before anything applies ({@link CastArbitration}).</li>
 * <li>Two casts of the same ability are not covered: re-pressing is the ordinary displace, and
 *     {@code "Blocking": {"Any": true}} must not make an ability un-re-pressable.</li>
 * <li>To be un-cancellable use {@code "Blocking": {"Any": true}}. A phase's
 *     {@code "Interruptable": false} does not stop {@code AbilitySystems.displace} in the same lane.</li>
 * </ul>
 */
public final class CastRules
{
    private static final String[] KEYS = { "Interrupting", "InterruptedBy", "Blocking", "BlockedBy" };

    private static final String[] RULE_KEYS = { "Tags", "Abilities", "Any", "Except" };

    public static final CastRules NONE = new CastRules(Rule.NONE, Rule.NONE, Rule.NONE, Rule.NONE);

    /** Who a rule reaches: tags, ability names, or everything. Tags and names are OR'd. */
    public static final class Selector
    {
        /**
         * Must live here, not on the outer class: {@link #NONE} is built while {@code CastRules}'s
         * statics are still initialising, where this array would still be null.
         */
        private static final int[] NO_ABILITIES = new int[0];

        static final Selector NONE = new Selector(false, Tags.EMPTY, NO_ABILITIES);

        private final boolean any;
        private final Tags tags;

        /** Interned {@link FieldPath#ABILITIES} indexes, sorted for binary search. */
        private final int[] abilities;

        private Selector(boolean any, Tags tags, int[] abilities)
        {
            this.any = any;
            this.tags = tags;
            this.abilities = abilities;
        }

        public boolean isEmpty() {
            return !this.any && this.tags.isEmpty() && this.abilities.length == 0;
        }

        /**
         * Tags match verbatim against the other side's expanded tags: {@code arcane.type} reaches
         * {@code arcane.type.combat}, not the reverse.
         */
        public boolean matches(int ability, @Nullable IntSet tags)
        {
            if (this.any) return true;
            if (this.abilities.length != 0 && Arrays.binarySearch(this.abilities, ability) >= 0) return true;
            return this.tags.containsAny(tags);
        }

        @Override
        public String toString()
        {
            if (this.any) return "Any";
            StringBuilder out = new StringBuilder();
            if (!this.tags.isEmpty()) out.append(this.tags);
            for (int ability : this.abilities)
            {
                if (out.length() > 0) out.append(", ");
                out.append(FieldPath.ABILITIES.name(ability));
            }
            return out.length() == 0 ? "-" : out.toString();
        }
    }

    /** One rule: who it claims, and who it takes back. */
    public static final class Rule
    {
        static final Rule NONE = new Rule(Selector.NONE, Selector.NONE);

        private final Selector named;
        private final Selector except;

        private Rule(Selector named, Selector except)
        {
            this.named = named;
            this.except = except;
        }

        public boolean isEmpty() {
            return this.named.isEmpty() && this.except.isEmpty();
        }

        /** Claim before any exception. */
        public boolean claims(int ability, @Nullable IntSet tags) {
            return this.named.matches(ability, tags);
        }

        /** On a running cast's rule this is an outright veto. */
        public boolean excepts(int ability, @Nullable IntSet tags) {
            return !this.except.isEmpty() && this.except.matches(ability, tags);
        }

        /** Starter-side reading: claimed and not excepted. */
        public boolean reaches(int ability, @Nullable IntSet tags) {
            return claims(ability, tags) && !excepts(ability, tags);
        }

        @Override
        public String toString()
        {
            if (isEmpty()) return "-";
            return this.except.isEmpty() ? this.named.toString() : this.named + " except " + this.except;
        }
    }

    private final Rule interrupting;
    private final Rule interruptedBy;
    private final Rule blocking;
    private final Rule blockedBy;

    private CastRules(Rule interrupting, Rule interruptedBy, Rule blocking, Rule blockedBy)
    {
        this.interrupting = interrupting;
        this.interruptedBy = interruptedBy;
        this.blocking = blocking;
        this.blockedBy = blockedBy;
    }

    // ======================== COMPILE ========================
    /**
     * Reads a {@code Rules} block over {@code inherited}. Composes per key, like {@code Bson.merge}:
     * an absent key inherits, a present empty one ({@code "Blocking": []}) clears just that rule.
     */
    public static CastRules compile(@Nullable BsonValue body, @Nullable CastRules inherited, AbilityCompile out)
    {
        CastRules fallback = inherited != null ? inherited : NONE;
        if (body == null || body.isNull()) return fallback;

        BsonDocument config = Bson.asDoc(body);
        if (config == null)
        {
            out.error("Rules", "expected an object of " + String.join(", ", KEYS));
            return fallback;
        }

        for (String key : config.keySet())
        {
            if (key.startsWith("$") || Arrays.asList(KEYS).contains(key)) continue;
            out.error("Rules", Bson.badWord(key, "cast rule", KEYS));
        }

        CastRules rules = new CastRules(
            rule(config, "Interrupting", fallback.interrupting, true, out),
            rule(config, "InterruptedBy", fallback.interruptedBy, false, out),
            rule(config, "Blocking", fallback.blocking, false, out),
            rule(config, "BlockedBy", fallback.blockedBy, true, out));

        // Anything that says nothing collapses to the shared NONE.
        return rules.isEmpty() ? NONE : rules;
    }

    /**
     * One rule: a bare tag list, or the long form with {@code Tags}, {@code Abilities}, {@code Any}
     * and {@code Except}.
     *
     * @param starterSide whether this key is asked of the starting cast
     */
    private static Rule rule(BsonDocument parent, String key, Rule inherited, boolean starterSide,
                             AbilityCompile out)
    {
        if (!Bson.has(parent, key)) return inherited;

        BsonValue body = Bson.get(parent, key);
        if (body.isArray() || body.isString())
            return build(selector(parent, key, out), Selector.NONE, key, starterSide, out);

        BsonDocument config = Bson.asDoc(body);
        if (config == null)
        {
            out.error("Rules." + key, "expected a list of tags, or { \"Tags\": [ ... ],"
                + " \"Abilities\": [ ... ], \"Any\": true, \"Except\": { ... } }");
            return Rule.NONE;
        }

        for (String inner : config.keySet())
        {
            if (inner.startsWith("$") || Arrays.asList(RULE_KEYS).contains(inner)) continue;
            out.error("Rules." + key, Bson.badWord(inner, "cast rule field", RULE_KEYS));
        }

        Selector named = selectorOf(config, key, out);
        Selector except = Bson.has(config, "Except")
            ? selector(config, "Except", out)
            : Selector.NONE;

        return build(named, except, key, starterSide, out);
    }

    private static Selector selectorOf(BsonDocument config, String key, AbilityCompile out)
    {
        boolean any = Bson.bool(config, "Any", false);
        Tags tags = CooldownKeys.tags(Bson.tagPaths(config, "Tags"));
        int[] abilities = abilities(Bson.strings(config, "Abilities"));

        if (any && (!tags.isEmpty() || abilities.length != 0))
        {
            out.error("Rules." + key, "\"Any\": true already names everything, so \"Tags\" or"
                + " \"Abilities\" beside it is either redundant or the opposite of what was meant."
                + " Use \"Except\" to carve things back out");
        }
        return any || !tags.isEmpty() || abilities.length != 0
            ? new Selector(any, tags, abilities)
            : Selector.NONE;
    }

    /** A selector under a key: {@code [ tags ]}, {@code "tag"}, or the object form. */
    private static Selector selector(BsonDocument parent, String key, AbilityCompile out)
    {
        BsonValue body = Bson.get(parent, key);
        if (body == null || body.isNull()) return Selector.NONE;

        if (body.isArray() || body.isString())
        {
            Tags tags = CooldownKeys.tags(Bson.tagPaths(parent, key));
            return tags.isEmpty() ? Selector.NONE : new Selector(false, tags, Selector.NO_ABILITIES);
        }

        BsonDocument config = Bson.asDoc(body);
        if (config == null)
        {
            out.error("Rules." + key, "expected a list of tags, or { \"Tags\": [ ... ],"
                + " \"Abilities\": [ ... ], \"Any\": true }");
            return Selector.NONE;
        }
        return selectorOf(config, key, out);
    }

    private static Rule build(Selector named, Selector except, String key, boolean starterSide,
                              AbilityCompile out)
    {
        // A bare Except is a veto on the running side, but on a starter's rule it excepts nothing.
        if (starterSide && named.isEmpty() && !except.isEmpty())
        {
            out.error("Rules." + key, "\"Except\" with no \"Tags\", \"Abilities\" or \"Any\": on "
                + key + " that is an exception to a rule nothing wrote, so it can never apply."
                + " A veto belongs on InterruptedBy or Blocking, which the cast being acted on owns");
            return Rule.NONE;
        }
        return named.isEmpty() && except.isEmpty() ? Rule.NONE : new Rule(named, except);
    }

    private static int[] abilities(@Nullable List<String> names)
    {
        if (names == null || names.isEmpty()) return Selector.NO_ABILITIES;

        int[] out = new int[names.size()];
        int count = 0;
        for (String name : names)
        {
            if (name == null || name.isEmpty()) continue;
            out[count++] = AbilityKey.intern(name).index();
        }
        if (count == 0) return Selector.NO_ABILITIES;

        int[] trimmed = count == out.length ? out : Arrays.copyOf(out, count);
        Arrays.sort(trimmed);
        return trimmed;
    }

    // ======================== ASKING ========================
    public boolean isEmpty()
    {
        return this.interrupting.isEmpty() && this.interruptedBy.isEmpty()
            && this.blocking.isEmpty() && this.blockedBy.isEmpty();
    }

    /** Whether this has running-side rules; the arbiter's fast reject for a parked cast. */
    public boolean answersStarts() {
        return !this.interruptedBy.isEmpty() || !this.blocking.isEmpty();
    }

    /** Whether a cast starting now ends a running one. The running side's veto is checked first. */
    public boolean interrupts(int startingAbility, @Nullable IntSet startingTags,
                              CastRules running, int runningAbility, @Nullable IntSet runningTags)
    {
        if (running.interruptedBy.excepts(startingAbility, startingTags)) return false;
        if (running.interruptedBy.claims(startingAbility, startingTags)) return true;
        return this.interrupting.reaches(runningAbility, runningTags);
    }

    /** Whether a running cast refuses one starting now. Only asked when it was not interrupted. */
    public boolean refusedBy(int startingAbility, @Nullable IntSet startingTags,
                             CastRules running, int runningAbility, @Nullable IntSet runningTags)
    {
        if (running.blocking.excepts(startingAbility, startingTags)) return false;
        if (running.blocking.claims(startingAbility, startingTags)) return true;
        return this.blockedBy.reaches(runningAbility, runningTags);
    }

    @Override
    public String toString()
    {
        return "CastRules{Interrupting=" + this.interrupting + ", InterruptedBy=" + this.interruptedBy
            + ", Blocking=" + this.blocking + ", BlockedBy=" + this.blockedBy + "}";
    }
}
