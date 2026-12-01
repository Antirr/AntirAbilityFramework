package me.antir.abilityframework.builtin.ability.data.cast;

import com.hypixel.hytale.codec.EmptyExtraInfo;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageCause;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructEntity;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import it.unimi.dsi.fastutil.ints.Int2FloatMap;
import me.antir.abilityframework.data.combat.CastProvenance;
import me.antir.abilityframework.data.combat.DamagePartition;
import me.antir.abilityframework.data.combat.DamageProfile;
import me.antir.abilityframework.data.combat.DamageChannel;
import me.antir.abilityframework.data.combat.DamageComposition;
import me.antir.abilityframework.data.combat.DamageMetadataRegistry;
import me.antir.abilityframework.data.combat.IDamageMetadata;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Builds and dispatches the {@link Damage} for an ability hit. {@link Decorator}s registered by host
 * projects run on every ability-built hit, in registration order, before dispatch, so a project can
 * stamp its own data onto hits from any ability.
 */
public final class CastDamage
{
    /** Registered once at setup, removed at shutdown. */
    public interface Decorator
    {
        void decorate(Damage damage, AbilityContext ctx, Ref<EntityStore> target);
    }

    private static final List<Decorator> DECORATORS = new CopyOnWriteArrayList<>();

    private CastDamage() {}

    public static void addDecorator(Decorator decorator)
    {
        if (decorator != null && !DECORATORS.contains(decorator)) DECORATORS.add(decorator);
    }

    public static void removeDecorator(Decorator decorator) {
        DECORATORS.remove(decorator);
    }

    /** Builds a hit without dispatching it, so the caller can attach its own components first. */
    public static Damage build(AbilityContext ctx, Ref<EntityStore> target, int cause, float amount) {
        return build(ctx, target, cause, amount, null, null);
    }

    /**
     * Order matters: provenance and authored metadata go on before the decorators (so a decorator can
     * read them and fuse with an authored descriptor rather than replace it); {@code types} goes on
     * after, so the authored set has the final say. A null {@code types} leaves the weapon's tags to
     * {@code DamageCompositionSystem}.
     */
    public static Damage build(AbilityContext ctx, Ref<EntityStore> target, int cause, float amount,
                               @Nullable DamageComposition types, @Nullable Map<String, IDamageMetadata> metadata)
    {
        Program program = ctx.cast().program;
        Damage damage = new Damage(
            new AbilitySource(ctx.getCasterRef(), responsibleFor(ctx), program == null ? AbilityKey.NONE : program.key(), ctx.getLevel()),
            cause, amount);

        // Interned id and expanded tags, so reactions match without a string compare per hit.
        CastProvenance.stamp(damage, provenanceOf(ctx, program));

        // apply copies each shared flyweight and folds its numeric into the accumulator, never the amount.
        if (metadata != null)
        {
            for (IDamageMetadata authored : metadata.values())
                IDamageMetadata.apply(damage, authored, ctx.getCasterRef(), target);
        }

        for (Decorator decorator : DECORATORS)
            decorator.decorate(damage, ctx, target);

        if (types != null) types.applyTo(damage);

        return damage;
    }

    /**
     * Who answers for the hit: a construct's owner (constructs have no stats, and an NPC given one as
     * attacker NPEs on the world thread; see {@link AbilitySource}). Goes through
     * {@link Subject#Owner} for its UUID re-linking; nested spawns report the original caster.
     *
     * @return the owner, else the caster; a hit must always name somebody
     */
    private static Ref<EntityStore> responsibleFor(AbilityContext ctx)
    {
        Ref<EntityStore> owner = Subject.Owner.resolve(ctx);
        return owner != null ? owner : ctx.getCasterRef();
    }

    /**
     * Which ability is behind this hit. A cast stamps its own program. A construct runs on
     * {@link Program#EMPTY}, so its hits fall back to {@code ConstructEntity.sourceAbility}, which
     * {@code Spawn} copies down nested spawns (a dome's slash reports the domain). Construct hits use
     * {@code moveIndex} -1: a pulse is not a move.
     *
     * @return null when no ability built this (a native swing), never a nameless -1 entry
     */
    @Nullable
    private static CastProvenance provenanceOf(AbilityContext ctx, @Nullable Program program)
    {
        if (program != null && program.abilityId() >= 0)
        {
            return new CastProvenance(program.abilityId(), ctx.cast().moveIndex,
                program.tags(), ctx.getCasterRef());
        }

        Ref<EntityStore> caster = ctx.getCasterRef();
        if (!caster.isValid()) return null;

        ConstructEntity construct = ctx.getComponent(caster, ConstructEntity.getComponentType());
        if (construct == null || construct.sourceAbility.isNone()) return null;

        // Looked up per hit: a reload reinstalls the table, though the key itself never goes stale.
        ProgramRegistry.Compiled compiled = ProgramRegistry.of(construct.sourceAbility);
        if (compiled == null || compiled.abilityIndex() < 0) return null;

        return new CastProvenance(compiled.abilityIndex(), -1, compiled.tags(), caster);
    }

    // ======================== DISPATCH ========================
    /**
     * Builds a hit, divides it, and lands it as however many events that comes to:
     *
     * <ol>
     *   <li>copy the authored composition (assets are shared flyweights);</li>
     *   <li>fill parts from the striker's channel strength, else from {@code Shares}, else
     *       {@link DamageComposition#seed} the {@code Amount} and {@link DamagePartition} it;</li>
     *   <li>fold in the striker's {@link DamageProfile} modifiers, emission and primary cause;</li>
     *   <li>build and invoke one {@link Damage} per emitted group, sequentially (invoke is synchronous).</li>
     * </ol>
     *
     * <p>{@code scale} multiplies every part, since a channelled hit's weight is not the verb's number.
     * Each emitted event gets its own copy of each descriptor, so one event's mutation cannot leak.
     *
     * @param amountValue the compiled amount, so the partition can ask which attribute weighted it
     * @return whether anything was dispatched
     */
    public static boolean dispatch(AbilityContext ctx, CommandBuffer<EntityStore> commands, Ref<EntityStore> target,
                                   int cause, float amount, float scale, @Nullable DamageComposition types,
                                   @Nullable Value amountValue, @Nullable Map<String, IDamageMetadata> metadata)
    {
        DamageComposition composition = types != null ? types.copy() : new DamageComposition();

        // Channel strength is already divided by cause: partitioning again would count it twice.
        float composed = compose(composition, ctx, amount, cause);
        if (composed > 0.0f)
        {
            if (scale != 1.0f) composition.scaleParts(scale);
            amount = composed * scale;
        }
        else
        {
            amount *= scale;
            if (amount <= 0.0f) return false;

            // Authored Shares are not partitioned either; only a seeded single part is.
            if (composition.applyShares(amount) <= 0.0f)
            {
                composition.seed(cause, amount);
                DamagePartition.partition(composition, ctx, amountValue, amount);
            }
        }

        DamageProfile profile = DamageProfile.of(ctx.getStore(), ctx.getCasterRef());
        composition.applyModifiers(profile != null ? profile.modifiers() : null);
        if (profile != null)
        {
            DamageComposition.Emission granted = profile.emission();
            if (granted != null) composition.setEmission(granted);

            // After the partition (which reads the primary). forcePrimary, not setPrimaryCauseId, which
            // would re-arm resolution and rebuild the parts from authored ids.
            String typed = profile.primaryCauseId(composition.channel());
            if (typed != null) composition.forcePrimary(DamageComposition.indexOf(typed));
        }

        boolean dispatched = false;
        for (DamageComposition.Emitted part : composition.emit(amount))
        {
            if (part.amount() <= 0.0f) continue;
            int primary = part.primary() != DamageComposition.ABSENT ? part.primary() : cause;
            commands.invoke(target, build(ctx, target, primary, part.amount(), viewOf(composition, part), metadata));
            dispatched = true;
        }
        return dispatched;
    }

    /**
     * Fills parts from the striker's strength on the composition's channel, plus the verb's flat
     * {@code base} on top.
     *
     * @return the total written, or 0 when there is no channel or no strength on it
     */
    private static float compose(DamageComposition composition, AbilityContext ctx, float base, int cause)
    {
        int channel = composition.channel();
        if (channel == DamageChannel.ABSENT) return 0.0f;

        Int2FloatMap strength = DamageProfile.strengthOf(ctx.getStore(), ctx.getCasterRef(), channel);
        if (strength == null) return 0.0f;

        float total = composition.addParts(strength, 1.0f);

        // A flat Amount rides on top ("a punch, plus this much"), divided by the verb's own Shares if
        // any. Added, so it does not retype the strength above.
        if (base > 0.0f)
        {
            float spread = composition.addShares(base);
            if (spread <= 0.0f)
            {
                composition.addPart(cause, base);
                spread = base;
            }
            total += spread;
        }
        return total;
    }

    /**
     * What one emitted event says it is made of: the whole composition for a fused hit (no
     * allocation), only its own group for a split one.
     */
    public static DamageComposition viewOf(DamageComposition composition, DamageComposition.Emitted part)
    {
        if (part.causes().length >= composition.size()) return composition;

        DamageComposition view = new DamageComposition();
        // Before the parts: naming the primary re-arms resolution, dropping existing parts.
        view.setPrimaryCauseId(DamageComposition.idOf(part.primary()));
        // Every split event keeps the channel, or channel-scoped defences would miss all but the first.
        view.forceChannel(composition.channel());
        for (int causeIndex : part.causes())
        {
            float share = composition.amountOf(causeIndex);
            if (share > 0.0f) view.setPart(causeIndex, share);
            else view.add(causeIndex);
        }
        return view;
    }

    // ======================== AUTHORING ========================
    /**
     * As {@link #parseTypes(BsonDocument, String, AbilityCompile)}, plus a sibling {@code "Channel"}
     * key (which wins over a channel inside {@code Types}).
     *
     * <pre>
     * { "DealDamage": { "Amount": 12, "Channel": "Unarmed" } }
     * { "DealDamage": { "Amount": 12, "Channel": "Technique", "Types": [ "Fire" ] } }
     * </pre>
     *
     * @return the composition, or null when both keys are absent or either failed to compile
     */
    @Nullable
    public static DamageComposition parseTypes(@Nullable BsonDocument config, String key, String channelKey,
                                         AbilityCompile out)
    {
        DamageComposition types = parseTypes(config, key, out);
        if (Bson.has(config, key) && types == null) return null;

        String channel = Bson.str(config, channelKey, null);
        if (channel == null || channel.isEmpty()) return types;

        if (DamageChannel.getIndex(channel) == DamageChannel.ABSENT)
        {
            out.error(channelKey, "'" + channel + "' is not a damage channel");
            return null;
        }

        // Channel-only composition; dispatch seeds the verb's Cause as the part.
        if (types == null) types = new DamageComposition();
        types.setChannelId(channel);
        return types;
    }

    /**
     * Compiles a verb's {@code "Metadata"} key into the descriptors its hits carry.
     *
     * <pre>
     * "Metadata": { "CursedDamage": { "Nature": "cursed", "BonusMultiplier": 1.2 } }
     * "Metadata": { "LimbTarget": { "Part": "RightArm" }, "Bleed": { "Stacks": 2 } }
     * </pre>
     *
     * <p>Keyed by {@link DamageMetadataRegistry} id (same form as item extensions), so at most one
     * descriptor per type. Unregistered ids and unreadable bodies are load errors.
     *
     * @return null when absent, or when present and failed (error emitted; tell apart with {@code Bson.has})
     */
    @Nullable
    public static Map<String, IDamageMetadata> parseMetadata(@Nullable BsonDocument config, String key,
                                                             AbilityCompile out)
    {
        BsonValue authored = Bson.get(config, key);
        if (authored == null || authored.isNull()) return null;

        if (!authored.isDocument())
        {
            out.error(key, "must be an object of descriptor id to body");
            return null;
        }

        Map<String, IDamageMetadata> metadata;
        try
        {
            metadata = DamageMetadataRegistry.CODEC.decode(authored, EmptyExtraInfo.EMPTY);
        }
        catch (RuntimeException failure)
        {
            // UnknownIdException: typically a descriptor from a plugin not on this server.
            out.error(key, failure.getMessage());
            return null;
        }

        if (metadata == null || metadata.isEmpty())
        {
            out.error(key, "needs at least one damage descriptor");
            return null;
        }
        return metadata;
    }

    /**
     * Compiles a verb's {@code "Types"} through {@link DamageComposition#CODEC} (same vocabulary as
     * item extensions and interactions), checking every id at load.
     *
     * <pre>
     * "Types": [ "Slashing", "Fire" ]
     * "Types": { "Causes": [ "Slashing", "Fire" ], "Primary": "First" }
     * "Types": { "Type": "Split", "Physical": 5, "Fire": 6 }
     * "Types": { "Primary": "Fire", "Shares": { "Fire": 0.3, "Technique": 0.7 } }
     * </pre>
     *
     * <p>{@code Shares} divides a scaled {@code Amount} in a fixed ratio; usually what an ability wants.
     *
     * @return the composition, or null when absent or failed to compile
     */
    @Nullable
    public static DamageComposition parseTypes(@Nullable BsonDocument config, String key, AbilityCompile out)
    {
        BsonValue authored = Bson.get(config, key);
        if (authored == null || authored.isNull()) return null;

        DamageComposition types;
        try
        {
            types = DamageComposition.CODEC.decode(authored, EmptyExtraInfo.EMPTY);
        }
        catch (RuntimeException failure)
        {
            out.error(key, failure.getMessage());
            return null;
        }

        if (types == null || types.isAuthoredEmpty())
        {
            out.error(key, "needs at least one damage cause");
            return null;
        }

        List<String> unknown = types.unknownCauseIds();
        if (!unknown.isEmpty())
        {
            out.error(key, "'" + unknown.get(0) + "' is not a damage cause");
            return null;
        }

        // An unknown channel resolves to ABSENT and would silently match no channel-scoped rule.
        String channel = types.channelId();
        if (channel != null && !channel.isEmpty() && DamageChannel.getIndex(channel) == DamageChannel.ABSENT)
        {
            out.error(key, "'" + channel + "' is not a damage channel");
            return null;
        }
        return types;
    }
}
