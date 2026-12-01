package me.antir.abilityframework.builtin.ability.data.actions.effect;

import com.hypixel.hytale.codec.EmptyExtraInfo;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.data.combat.DamageProfile;
import me.antir.abilityframework.data.combat.DamageComposition;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Grants a keyed {@link DamageProfile} entry that retypes, strengthens and resists an entity's hits
 * (including hits this ability does not deal, e.g. a combat card's), until lifted.
 *
 * <pre>
 * { "TypeDamage": { "Source": "red_scale", "Channel": "Melee", "Primary": "Blood", "Priority": 10 } }
 * { "TypeDamage": { "Source": "red_scale", "Channel": "Melee",
 *                   "Add": { "Blood": "1 + 0.35 * Level" }, "Percent": { "Blood": "@Melee" } } }
 * { "TypeDamage": { "Source": "hardened", "Resist": { "Physical": 2 },
 *                   "ResistPercent": { "CursedEnergy": 0.35, "Fire": -0.5 } } }
 * { "TypeDamage": { "Source": "divergence", "Type": "Split", "Target": "Target" } }
 * { "ClearDamageType": "red_scale" }
 * </pre>
 *
 * <ul>
 * <li>The body is a {@link DamageComposition} block ({@code Type}, {@code Primary},
 *     {@code Modifiers}, {@code Channel}). Amounts in it ({@code "Blood": 5}) and bare tag lists are
 *     load errors.</li>
 * <li>{@code "Add"}: flat points under a cause; {@code "Percent"}: a fraction of everything else on
 *     the channel. Value expressions, resolved once at cast in the caster's context.</li>
 * <li>{@code "Resist"} / {@code "ResistPercent"}: flat or fractional reduction, folded per damage
 *     part and matched up the cause {@code Inherits} chain. A negative fraction is a
 *     vulnerability.</li>
 * <li>{@code "Channel"} scopes the whole grant to that channel and its children.</li>
 * <li>{@code "Priority"}: highest wins when stances disagree on the primary cause; ties go to
 *     insertion order.</li>
 * <li>{@code "Source"}: the key (default: the ability id). Same key replaces;
 *     {@code ClearDamageType} lifts one source.</li>
 * <li>Not persisted: whatever holds the grant (marker, channel, pulse) must re-grant after relog.</li>
 * </ul>
 */
public final class TypeDamage implements IAction
{
    /** One authored {@code Add}/{@code Percent}/{@code Resist}/{@code ResistPercent} entry. */
    private record Part(String causeId, String channelId, Value amount, boolean relative, boolean mitigating) {}

    private static final Part[] NO_PARTS = new Part[0];

    private final Subject subject;
    private final String source;

    /** Null for a lift. */
    @Nullable
    private final DamageProfile.Grant grant;

    /** Resolved at cast and folded onto {@link #grant}. */
    private final Part[] parts;

    private TypeDamage(Subject subject, String source, @Nullable DamageProfile.Grant grant, Part[] parts)
    {
        this.subject = subject;
        this.source = source;
        this.grant = grant;
        this.parts = parts;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);

        DamageComposition types;
        try
        {
            types = DamageComposition.CODEC.decode(composition(config), EmptyExtraInfo.EMPTY);
        }
        catch (RuntimeException failure)
        {
            out.error("TypeDamage", failure.getMessage());
            return;
        }
        if (types == null)
        {
            out.error("TypeDamage", "a damage-type grant needs a Primary, a Type or Modifiers");
            return;
        }

        List<String> unknown = types.unknownCauseIds();
        if (!unknown.isEmpty())
        {
            out.error("TypeDamage", "'" + unknown.get(0) + "' is not a damage cause");
            return;
        }

        // An amount would describe one blow; nothing reads it here.
        if (types.totalAmount() > 0.0f)
        {
            out.error("TypeDamage", "a grant carries no amounts — those belong to the verb that deals "
                + "the hit; write \"Primary\", \"Type\" or \"Modifiers\"");
            return;
        }

        String channel = types.channelId();
        Part[] parts = parts(config, channel, out);
        if (parts == null) return;

        DamageProfile.Grant grant = new DamageProfile.Grant(
            types.hasAuthoredEmission() ? types.emission() : null,
            types.primaryCauseId(),
            channel,
            Bson.i(config, "Priority", 0),
            types.modifiers(),
            DamageProfile.Contribution.EMPTY_ARRAY,
            DamageProfile.Mitigation.EMPTY_ARRAY);
        if (grant.isEmpty() && parts.length == 0)
        {
            out.error("TypeDamage", "a grant that says nothing would do nothing; write \"Primary\", "
                + "\"Type\", \"Modifiers\", \"Add\", \"Percent\", \"Resist\" or \"ResistPercent\"");
            return;
        }

        out.emit(new TypeDamage(Subject.of(config, "Target", out, Subject.Caster),
            Bson.str(config, "Source", out.abilityId()), grant, parts));
    }

    /**
     * Value field names carry the cause so a value modifier can reach each one. Null on a load
     * error.
     */
    @Nullable
    private static Part[] parts(BsonDocument config, @Nullable String channel, AbilityCompile out)
    {
        List<Part> parts = new java.util.ArrayList<>(2);
        if (!read(config, "Add", false, false, channel, parts, out)) return null;
        if (!read(config, "Percent", true, false, channel, parts, out)) return null;
        if (!read(config, "Resist", false, true, channel, parts, out)) return null;
        if (!read(config, "ResistPercent", true, true, channel, parts, out)) return null;
        return parts.isEmpty() ? NO_PARTS : parts.toArray(NO_PARTS);
    }

    private static boolean read(BsonDocument config, String key, boolean relative, boolean mitigating,
                                @Nullable String channel, List<Part> parts, AbilityCompile out)
    {
        BsonDocument block = Bson.doc(config, key);
        if (block == null) return true;

        for (var entry : block.entrySet())
        {
            String cause = entry.getKey();
            if (cause.startsWith("$")) continue;

            if (DamageComposition.indexOf(cause) == DamageComposition.ABSENT)
            {
                out.error("TypeDamage." + key, "'" + cause + "' is not a damage cause");
                return false;
            }
            parts.add(new Part(cause, channel,
                out.value(entry.getValue(), "TypeDamage." + key + "." + cause, 0f), relative, mitigating));
        }
        return true;
    }

    /**
     * The block minus this verb's own keys: the composition codec treats unreserved keys as causes
     * and would warn about each one at load.
     */
    private static BsonDocument composition(BsonDocument config)
    {
        BsonDocument out = new BsonDocument();
        for (var entry : config.entrySet())
        {
            switch (entry.getKey())
            {
                case "Source", "Target", "Priority", "Add", "Percent", "Resist", "ResistPercent" -> { }
                default -> out.put(entry.getKey(), entry.getValue());
            }
        }
        return out;
    }

    public static void compileClear(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String source = Bson.isScalar(body) ? Bson.asString(body)
            : Bson.str(config, "Source", out.abilityId());
        out.emit(new TypeDamage(Subject.of(config, "Target", out, Subject.Caster), source, null, NO_PARTS));
    }

    // ======================== RUNNING ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        CommandBuffer<EntityStore> commands = ctx.commandBuffer();
        if (target == null || !target.isValid() || commands == null) return;

        if (this.grant == null)
        {
            DamageProfile.revoke(commands, target, this.source);
            return;
        }
        DamageProfile.grant(commands, target, this.source, resolve(ctx));
    }

    /**
     * The grant with this cast's contributions and mitigations. Non-positive contributions are
     * dropped (a negative one would break the channel total); non-zero mitigations are kept, negative
     * meaning vulnerability.
     */
    private DamageProfile.Grant resolve(AbilityContext ctx)
    {
        if (this.parts.length == 0) return this.grant;

        List<DamageProfile.Contribution> contributions = new java.util.ArrayList<>(this.parts.length);
        List<DamageProfile.Mitigation> mitigations = new java.util.ArrayList<>(0);
        for (Part part : this.parts)
        {
            float amount = part.amount().get(ctx);
            if (part.mitigating())
            {
                if (amount != 0.0f)
                    mitigations.add(new DamageProfile.Mitigation(part.channelId(), part.causeId(), amount, part.relative()));
            }
            else if (amount > 0.0f)
                contributions.add(new DamageProfile.Contribution(part.channelId(), part.causeId(), amount, part.relative()));
        }
        return new DamageProfile.Grant(this.grant.emission(), this.grant.primaryCauseId(),
            this.grant.primaryChannelId(), this.grant.primaryPriority(), this.grant.modifiers(),
            contributions.toArray(DamageProfile.Contribution.EMPTY_ARRAY),
            mitigations.toArray(DamageProfile.Mitigation.EMPTY_ARRAY));
    }
}
