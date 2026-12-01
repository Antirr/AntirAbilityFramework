package me.antir.abilityframework.builtin.ability.data.unlock.requirements;

import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.components.AbilityStorageComponent;
import me.antir.abilityframework.builtin.ability.data.LearnedAbility;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;
import me.antir.abilityframework.builtin.ability.data.unlock.IRequirement;
import me.antir.abilityframework.builtin.ability.data.unlock.RequirementContext;
import me.antir.abilityframework.builtin.ability.data.unlock.RequirementText;
import me.antir.abilityframework.builtin.ability.data.unlock.Signals;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Met when the entity knows another ability, optionally at a level, named by id or by tag:
 *
 * <pre>{@code
 * { "Ability": "Pull_Orb" }
 * { "Ability": { "Id": "Push_Orb", "Level": 3 } }
 * { "Ability": { "Tag": "arcane.class.domain" } }              // knows SOME domain
 * { "Ability": { "Tag": "arcane.class.domain", "Level": 3 } }
 * }</pre>
 *
 * <ul>
 * <li>{@code Level} defaults to 1; {@code "Ability": "X"} is the same as {@code {"Id": "X"}}.</li>
 * <li>Exactly one of {@code Id} and {@code Tag}; both is a compile error.</li>
 * <li>A tag form matches any learned row carrying the tag at or above the level. Use the full dotted
 *     spelling: tags expand by prefix only, so a bare leaf matches nothing.</li>
 * <li>A tag form does not exclude the gated ability itself, so an ability carrying the tag it gates on
 *     self-satisfies once learned.</li>
 * <li>Stores the id, not the interned index: indices are not stable across reloads.</li>
 * </ul>
 */
public final class AbilityRequirement implements IRequirement
{
    /** Null for the tag form. */
    @Nullable
    private final String abilityId;
    /** {@link #abilityId} as a key, made once here; null for a tag requirement. */
    @Nullable
    private final AbilityKey ability;

    /** Null for the id form. */
    @Nullable
    private final String tag;

    private final int level;

    /** Null for a tag form, which is polled. */
    @Nullable
    private final String signal;

    private AbilityRequirement(@Nullable String abilityId, @Nullable String tag, int level)
    {
        this.abilityId = abilityId;
        this.ability = abilityId != null ? AbilityKey.of(abilityId) : null;
        this.tag = tag;
        this.level = Math.max(1, level);
        this.signal = abilityId != null ? Signals.ability(abilityId) : null;
    }

    /** Reads either authored form; null having reported why. */
    @Nullable
    public static IRequirement compile(@Nullable BsonValue body, AbilityCompile out)
    {
        String id;
        String tag = null;
        int level = 1;

        BsonDocument config = Bson.asDoc(body);
        if (config != null)
        {
            // "Ability"/"AtLeast" alias Id/Level for the "AbilityLevel" spelling used by skill trees
            // and item wield gates.
            id = Bson.str(config, "Id", "");
            if (id == null || id.isEmpty()) id = Bson.str(config, "Ability", "");

            tag = Bson.str(config, "Tag", "");

            level = Bson.has(config, "Level") ? Bson.i(config, "Level", 1) : Bson.i(config, "AtLeast", 1);
        }
        else id = Bson.asString(body);

        boolean hasId = id != null && !id.isEmpty();
        boolean hasTag = tag != null && !tag.isEmpty();

        if (hasId && hasTag)
        {
            out.error("Ability", "names both an Id ('" + id + "') and a Tag ('" + tag + "');"
                + " one requirement asks one question — write two rows if you mean both");
            return null;
        }

        if (hasTag)
        {
            // Not validated: a tag declared by a later file does not exist yet.
            return new AbilityRequirement(null, tag, level);
        }

        if (!hasId)
        {
            out.error("Ability", "names no ability; write \"Ability\": \"Some_Id\","
                + " \"Ability\": { \"Id\": \"Some_Id\", \"Level\": 3 } or"
                + " \"Ability\": { \"Tag\": \"some.class.tag\" }");
            return null;
        }

        if (id.equalsIgnoreCase(out.abilityId()))
        {
            out.error("Ability", "'" + id + "' gates itself, which can never open");
            return null;
        }
        return new AbilityRequirement(id, null, level);
    }

    @Override
    public boolean isMet(RequirementContext ctx)
    {
        // An ability that moved to Ability7 answers from its set: by id, or by the A7 label a host aliased this tag to.
        if (metOnAbility7(ctx)) return true;

        AbilityStorageComponent storage = ctx.component(AbilityStorageComponent.getComponentType());
        if (storage == null) return false;

        if (this.tag != null) return knowsTagged(storage);

        LearnedAbility row = storage.getRow(this.ability);
        return row != null && row.level() >= this.level;
    }

    /** Gen-4 tag -> the Ability7 label that means the same family (a host's mapping: arcane.class.domain -> Barrier.Domain). */
    private static final java.util.Map<String, String> A7_LABELS = new java.util.concurrent.ConcurrentHashMap<>();

    /** Lets {@code { "Type": "Ability", "Tag": tag }} count an Ability7 ability carrying {@code label}. */
    public static void aliasA7Label(String tag, String label) {
        A7_LABELS.put(tag, label);
    }

    private boolean metOnAbility7(RequirementContext ctx)
    {
        var type = me.antir.abilityframework.builtin.ability7.Ability7.abilitySetType();
        var set = type != null ? ctx.component(type) : null;
        if (set == null) return false;
        if (this.tag == null)
        {
            int slot = set.slotOf(this.abilityId);
            return slot >= 0 && set.get(slot).level >= this.level;
        }
        String label = A7_LABELS.get(this.tag);
        if (label == null) return false;
        for (int i = 0; i < set.count(); i++)
        {
            var inst = set.get(i);
            if (inst.resolved == null || inst.level < this.level) continue;
            for (String l : inst.resolved.labels) if (l.equals(label)) return true;
        }
        return false;
    }

    private boolean knowsTagged(AbilityStorageComponent storage)
    {
        for (AbilityKey key : ProgramRegistry.keysWithTag(this.tag))
        {
            LearnedAbility row = storage.getRow(key);
            if (row != null && row.level() >= this.level) return true;
        }
        return false;
    }

    /**
     * An id form watches {@code Ability:<id>} (raised by learn, unlearn and level change). A tag form
     * has no single-subject signal, so it is polled by {@code UnlockSystems.Sweep}.
     */
    @Override
    public void collectSignals(SignalSink sink)
    {
        if (this.signal == null) sink.polled();
        else sink.watch(this.signal);
    }

    @Override
    public String describe()
    {
        String name = this.tag != null ? "any " + leafOf(this.tag) : RequirementText.abilityName(this.abilityId);
        return this.level > 1 ? name + " level " + this.level : name;
    }

    /** The readable end of a dotted tag: {@code arcane.class.domain} reads as "domain". */
    private static String leafOf(String tag) {
        return tag.substring(tag.lastIndexOf('.') + 1).replace('-', ' ');
    }

    @Nullable
    public String abilityId() {
        return this.abilityId;
    }

    @Nullable
    public String tag() {
        return this.tag;
    }

    public int level() {
        return this.level;
    }

    @Override
    public String toString()
    {
        String subject = this.tag != null ? "#" + this.tag : this.abilityId;
        return "Ability{" + subject + (this.level > 1 ? " lv" + this.level : "") + "}";
    }
}
