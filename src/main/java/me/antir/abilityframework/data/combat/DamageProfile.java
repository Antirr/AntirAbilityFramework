package me.antir.abilityframework.data.combat;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.ints.Int2FloatMap;
import it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap;
import me.antir.abilityframework.AbilityFrameworkPlugin;
import me.antir.abilityframework.components.PendingAttach;
import me.antir.abilityframework.data.combat.DamageComposition.Emission;
import me.antir.abilityframework.data.combat.DamageComposition.CauseModifier;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * How THIS entity fights: what its hits are worth and made of, and what it does not take back.
 *
 * <p>The per-entity half of {@link DamageComposition}, for everything an ability asset cannot know
 * about. An ability authors what its own hit is made of. What it cannot author is the fighter
 * swinging it, or the one being hit: a stance that makes every strike partly cursed, a trait that
 * makes the cursed part land as its own number, a hardened body that shrugs off the physical half of
 * a blow. Those belong to the entity, arrive and leave at runtime, and must reach hits from abilities
 * whose authors never heard of them.
 *
 * <h2>Both ends of the blow, on purpose</h2>
 * A grant states offence and defence together, because a stance is one thing. Reinforcement hardens
 * the body and sharpens the fist: one source, one key, one lifetime, and no window in which a fighter
 * is still resisting with a stance they have stopped hitting with. Splitting it across two components
 * would be two grants to keep in step and two reads on every damage event.
 *
 * <p>The two halves are NOT mirror images, and the asymmetry is the design (see
 * {@link DamageChannel}). Offence keys on channel: body strength raises your fists and has no
 * business raising the physical fraction of a technique thrown from the same hand. Defence keys on
 * cause: a body absorbs the physical part of a punch, a blade and a falling rock identically, and
 * does not care what swung. So a {@link Contribution} names a channel and a {@link Mitigation}
 * usually does not.
 *
 * <h2>Keyed, like an attribute modifier</h2>
 * Every grant carries the key of whoever granted it, so applying the same stance twice is idempotent
 * and revoking lifts exactly what that source added. The key is the whole contract: there is no
 * refcount, no stack, and a second grant under the same key REPLACES the first.
 *
 * <h2>What a grant does not have to say</h2>
 * Notably, not "my damage is cursed energy". That is not a grant at all: an attribute modifier keyed
 * {@code CursedEnergy:something} already says it, and any hit weighted by that attribute divides
 * itself accordingly with nothing granted here (see {@link DamagePartition}).
 */
public final class DamageProfile implements Component<EntityStore>
{
    /**
     * One source's contribution. Any field may be absent; a grant that says nothing is ignored.
     *
     * <p>{@code primaryCauseId} is the cause this fighter's hits READ as, which is a different
     * question from what they are made of and is the one thing the attribute breakdown cannot
     * answer. The breakdown divides a hit by where the strength came from and the heaviest part then
     * names it — correct nearly always, and wrong for exactly the case a stance exists to express: a
     * technique that turns a punch into something else in kind without being most of its weight.
     */
    public record Grant(@Nullable Emission emission, @Nullable String primaryCauseId,
                        @Nullable String primaryChannelId, int primaryPriority,
                        @Nonnull CauseModifier[] modifiers, @Nonnull Contribution[] contributions,
                        @Nonnull Mitigation[] mitigations)
    {
        /** The four-field form, for a claim that applies however the blow was delivered. */
        public Grant(@Nullable Emission emission, @Nullable String primaryCauseId,
                     @Nonnull CauseModifier[] modifiers, @Nonnull Contribution[] contributions) {
            this(emission, primaryCauseId, null, 0, modifiers, contributions, Mitigation.EMPTY_ARRAY);
        }

        /** The three-field form, for a grant that adds no contribution of its own. */
        public Grant(@Nullable Emission emission, @Nullable String primaryCauseId,
                     @Nonnull CauseModifier[] modifiers) {
            this(emission, primaryCauseId, null, 0, modifiers, Contribution.EMPTY_ARRAY, Mitigation.EMPTY_ARRAY);
        }

        /** The two-field form, for a grant with no opinion on what its hits read as. */
        public Grant(@Nullable Emission emission, @Nonnull CauseModifier[] modifiers) {
            this(emission, null, null, 0, modifiers, Contribution.EMPTY_ARRAY, Mitigation.EMPTY_ARRAY);
        }

        /** A grant that only declares what a channel's strength is made of. */
        public static Grant contributing(@Nonnull Contribution... contributions) {
            return new Grant(null, null, null, 0, CauseModifier.EMPTY_ARRAY, contributions, Mitigation.EMPTY_ARRAY);
        }

        /** A grant that only decides how many events a hit becomes. */
        public static Grant emitting(@Nonnull Emission emission) {
            return new Grant(emission, null, CauseModifier.EMPTY_ARRAY);
        }

        /** A grant that only scales particular damage types. */
        public static Grant modifying(@Nonnull CauseModifier... modifiers) {
            return new Grant(null, null, modifiers);
        }

        /** A grant that only retypes what this fighter's hits read as, however they are delivered. */
        public static Grant typing(@Nonnull String primaryCauseId) {
            return new Grant(null, primaryCauseId, CauseModifier.EMPTY_ARRAY);
        }

        /** A grant that only declares what this fighter does not take. */
        public static Grant mitigating(@Nonnull Mitigation... mitigations) {
            return new Grant(null, null, null, 0, CauseModifier.EMPTY_ARRAY, Contribution.EMPTY_ARRAY, mitigations);
        }

        /**
         * The two halves of a stance in one grant, which is why they share a component rather than
         * sitting on two.
         *
         * <p>Reinforcement hardens the body and sharpens the fist. That is one source, one key and one
         * lifetime: whatever lifts it lifts both, and there is no window in which a fighter is still
         * resisting with a stance they have stopped hitting with.
         */
        public static Grant fighting(@Nonnull Contribution[] contributions, @Nonnull Mitigation[] mitigations) {
            return new Grant(null, null, null, 0, CauseModifier.EMPTY_ARRAY, contributions, mitigations);
        }

        /**
         * A grant that retypes only what this fighter's hits ON ONE CHANNEL read as.
         *
         * <p>A channel because a claim is nearly always about a WAY of fighting rather than about the
         * fighter: hardening the body changes what a punch and a grip read as and has no business
         * touching a technique thrown from the same hand. Naming {@code null} is the whole-fighter
         * claim, which is what {@link #typing(String)} is.
         *
         * <p>Priority because two claims on one channel is not an error and the answer is not "the
         * first one". Flowing Red Scale worn over a reinforcement really is blood rather than cursed
         * energy — a change in KIND outranks a change in degree — and that ordering belongs to the
         * things making the claims, not to whichever happened to be granted first.
         */
        public static Grant typing(@Nullable String primaryChannelId, @Nonnull String primaryCauseId, int priority) {
            return new Grant(null, primaryCauseId, primaryChannelId, priority,
                CauseModifier.EMPTY_ARRAY, Contribution.EMPTY_ARRAY, Mitigation.EMPTY_ARRAY);
        }

        public boolean isEmpty() {
            return emission == null && primaryCauseId == null && modifiers.length == 0
                && contributions.length == 0 && mitigations.length == 0;
        }
    }

    /**
     * One part of what a channel's strength is MADE of.
     *
     * <p>The difference from {@link CauseModifier} is the one thing to keep straight here: a modifier
     * SCALES a part that already exists, and a contribution CREATES one. {@code x1.3 CursedEnergy}
     * applied to a hit with no cursed energy in it scales zero and does nothing, silently — which is
     * why reinforcement needs both halves, a contribution that puts the cursed share there and a
     * modifier that can then amplify it.
     *
     * <p>{@code channelId} null means every channel, which is the right default for the same reason
     * {@link DamageChannel#matches} treats ABSENT as a wildcard: a claim about a cause is a claim
     * about that cause however it arrives.
     *
     * <h3>These ARE the magnitude</h3>
     * A hit delivered on a channel is worth the sum of every contribution granted for it. So
     * publishing 10 is publishing 10 points of damage, under that cause, for anything thrown on that
     * channel. Exactly one thing should publish any given source of strength — an attribute that
     * already feeds a channel through a {@code "Type": "Damage"} output must not also be granted here
     * by hand, or the channel counts it twice.
     *
     * <h3>Absolute and relative</h3>
     * {@code relative} makes the amount a FRACTION of everything absolute on the channel rather than a
     * number of points, which is what "your punches hit 30% harder, and that extra is blood" needs. It
     * is the contribution form of a multiplicative modifier, with one difference that matters: the
     * amplification is credited to the cause that bought it instead of being smeared over whatever was
     * already there.
     *
     * <p>Relatives are summed and applied once ({@code total x (1 + Sigma)}), never compounded, which
     * is the same rule the attribute modifier pipeline follows — so two stances each worth +30% come
     * to +60% and not +69%, and neither one's answer depends on which landed first.
     */
    public record Contribution(@Nullable String channelId, @Nonnull String causeId, float amount, boolean relative)
    {
        public static final Contribution[] EMPTY_ARRAY = new Contribution[0];

        /** An absolute contribution: this many points of damage on this channel. */
        public Contribution(@Nullable String channelId, @Nonnull String causeId, float amount) {
            this(channelId, causeId, amount, false);
        }

        /** A contribution on every channel, for a cause that does not care how it was delivered. */
        public Contribution(@Nonnull String causeId, float amount) {
            this(null, causeId, amount, false);
        }
    }

    /**
     * How much of an incoming hit this fighter does NOT take, and of what.
     *
     * <p>The mirror of {@link Contribution}, and the asymmetry between the two is the design rather
     * than an oversight. A contribution nearly always names a CHANNEL, because what makes you hit hard
     * is a way of fighting: body strength raises your fists and has no business raising the physical
     * fraction of a technique thrown from the same hand. A mitigation nearly always names only a
     * CAUSE and leaves {@code channelId} null, because a body absorbs the physical part of a punch, a
     * blade and a falling rock identically and does not care what swung. Scoping one to a channel is
     * for the exception, armour that answers melee and nothing else.
     *
     * <p>The cause is matched through the {@link DamageComposition#inheritsFrom} walk, so one written
     * against {@code Physical} reduces a {@code Slashing} part without naming the leaf, exactly as a
     * {@link CauseModifier} reaches one.
     *
     * <h3>Absolute and relative</h3>
     * {@code relative} makes the amount a FRACTION of the part it matched rather than a number of
     * points. Relatives are summed and applied once ({@code part x (1 - Sigma)}), never compounded, so
     * two sources each worth 30% come to 60% and not 51%, and neither one's answer depends on which
     * was granted first. That is the same rule contributions follow and the same rule the attribute
     * modifier pipeline follows.
     *
     * <p>A NEGATIVE relative is a vulnerability: {@code -0.5} against Fire means fire parts land for
     * half again. The multiplier is clamped at zero, never below, so nothing can turn a resistance
     * into healing by over-granting.
     *
     * <h3>Per part, which is the whole point</h3>
     * A 20-point sword swing from a reinforced striker arrives as 14 Slashing and 6 CursedEnergy. A
     * 35% Physical mitigation takes the Slashing part to 9.1 and leaves the cursed 6 alone. Doing the
     * same thing as a damage system that multiplies the TOTAL is what makes "35% physical resist"
     * quietly eat the cursed part too, and it is why this lives here rather than in a system of its
     * own beside every other reducer.
     */
    public record Mitigation(@Nullable String channelId, @Nonnull String causeId, float amount, boolean relative)
    {
        public static final Mitigation[] EMPTY_ARRAY = new Mitigation[0];

        /** A flat mitigation: this many points removed from parts under this cause. */
        public Mitigation(@Nullable String channelId, @Nonnull String causeId, float amount) {
            this(channelId, causeId, amount, false);
        }

        /** A flat mitigation however the blow was delivered, which is the ordinary shape. */
        public Mitigation(@Nonnull String causeId, float amount) {
            this(null, causeId, amount, false);
        }

        /** A fraction of whatever arrives under this cause, however it was delivered. */
        public static Mitigation percent(@Nonnull String causeId, float fraction) {
            return new Mitigation(null, causeId, fraction, true);
        }

        /** A fraction of whatever arrives under this cause, delivered on this channel. */
        public static Mitigation percent(@Nullable String channelId, @Nonnull String causeId, float fraction) {
            return new Mitigation(channelId, causeId, fraction, true);
        }
    }

    /** Insertion ordered so the first emission grant wins deterministically across restarts. */
    private final Map<String, Grant> grants = new LinkedHashMap<>(2);

    /**
     * Every grant's contributions flattened with their channel and cause interned, rebuilt whenever a
     * grant lands or leaves.
     *
     * <p>Cached because the read is per HIT and the write is per stance change, which is the ratio
     * that decides where the work belongs. Invalidated by nulling rather than by a version counter:
     * there is exactly one mutation site pair (grant/revoke) and nulling cannot drift out of step with
     * a number the way a counter can.
     */
    private transient Contribution[] flatContributions;
    private transient Mitigation[] flatMitigations;
    private transient int[] mitigationChannels;
    private transient int[] mitigationCauses;
    private transient int[] flatChannels;
    private transient int[] flatCauses;

    public static ComponentType<EntityStore, DamageProfile> getComponentType() {
        return AbilityFrameworkPlugin.damageProfileType();
    }

    // ======================== GRANTS ========================
    /**
     * Adds or replaces {@code source}'s grant, attaching the component if the entity has none.
     *
     * <p>Attaches through {@link PendingAttach} rather than the command buffer directly, because a
     * buffer cannot see its own pending adds and two sources granting on one tick would otherwise
     * both queue an add.
     */
    public static void grant(@Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull Ref<EntityStore> ref,
                             @Nonnull String source, @Nonnull Grant grant)
    {
        if (grant.isEmpty())
        {
            revoke(accessor, ref, source);
            return;
        }
        ComponentType<EntityStore, DamageProfile> type = getComponentType();
        if (type == null) return;
        DamageProfile profile = PendingAttach.attach(accessor, ref, type, DamageProfile::new, tickOf(accessor));
        if (profile != null)
        {
            profile.grants.put(source, grant);
            profile.flatContributions = null;
            profile.flatMitigations = null;
        }
    }

    /** Drops {@code source}'s grant. A no-op when it never granted, or when the entity has no profile. */
    public static void revoke(@Nonnull ComponentAccessor<EntityStore> accessor, @Nonnull Ref<EntityStore> ref,
                              @Nonnull String source)
    {
        DamageProfile profile = of(accessor, ref);
        if (profile != null && profile.grants.remove(source) != null)
        {
            profile.flatContributions = null;
            profile.flatMitigations = null;
        }
    }

    /**
     * The profile on an entity, or null when nothing has granted anything.
     *
     * <p>Reads through {@link PendingAttach} so a grant made earlier in the same tick is visible: an
     * ability that raises a stance and swings in one action list is the ordinary case, not the exotic
     * one, and a plain component read would answer with the profile as it was before the stance.
     */
    @Nullable
    public static DamageProfile of(@Nullable ComponentAccessor<EntityStore> accessor, @Nullable Ref<EntityStore> ref)
    {
        if (accessor == null || ref == null || !ref.isValid()) return null;
        ComponentType<EntityStore, DamageProfile> type = getComponentType();
        return type == null ? null : PendingAttach.find(accessor, ref, type, tickOf(accessor));
    }

    private static long tickOf(@Nonnull ComponentAccessor<EntityStore> accessor)
    {
        EntityStore external = accessor.getExternalData();
        return external != null && external.getWorld() != null ? external.getWorld().getTick() : 0L;
    }

    public boolean isEmpty() {
        return grants.isEmpty();
    }

    @Nullable
    public Grant get(@Nonnull String source) {
        return grants.get(source);
    }

    // ======================== READING ========================
    /**
     * The emission this entity's hits should use, or null when no grant has an opinion and the
     * composition's own {@code Type} stands.
     *
     * <p>First grant wins rather than last or "most aggressive". Splitting is not strictly stronger
     * than fusing — a trait that splits and a vow that insists on one number are both meaningful —
     * so the rule is the boring one, and insertion order makes it repeatable.
     */
    @Nullable
    public Emission emission()
    {
        for (Grant grant : grants.values())
        {
            if (grant.emission() != null) return grant.emission();
        }
        return null;
    }

    /**
     * The cause this entity's hits should read as, whatever the channel. For a caller with no hit in
     * hand — a readback, a tooltip — rather than for dispatch, which always has one.
     */
    @Nullable
    public String primaryCauseId() {
        return primaryCauseId(DamageChannel.ABSENT);
    }

    /**
     * The cause a hit delivered on {@code channelIndex} should read as, or null when no grant has an
     * opinion about it and the composition's own primary stands.
     *
     * <p>Highest {@code primaryPriority} wins, insertion order breaking a tie — so two stances
     * disagreeing is settled by what they said about each other rather than by which was applied
     * first, and the tie-break that remains is still repeatable across restarts.
     *
     * <p>A claim naming no channel applies to every hit, matching the way a contribution or modifier
     * with no channel does. A claim naming one is collected through the {@link DamageChannel}
     * inheritance walk, so {@code Melee} catches a fist and a grip without naming either — and misses
     * a technique, which is the entire point of scoping it.
     *
     * <p>An {@link DamageChannel#ABSENT} argument means "asking about no channel in particular" and
     * collects only the unscoped claims. That is deliberately NOT the wildcard the ancestor side is:
     * a hit that never said how it was delivered has not earned a claim written about a way of
     * fighting.
     */
    @Nullable
    public String primaryCauseId(int channelIndex)
    {
        String best = null;
        int bestPriority = Integer.MIN_VALUE;
        for (Grant grant : grants.values())
        {
            if (grant.primaryCauseId() == null) continue;

            String scope = grant.primaryChannelId();
            if (scope != null && !scope.isEmpty())
            {
                if (channelIndex == DamageChannel.ABSENT) continue;
                if (!DamageChannel.matches(channelIndex, DamageChannel.getIndex(scope))) continue;
            }
            if (grant.primaryPriority() > bestPriority)
            {
                best = grant.primaryCauseId();
                bestPriority = grant.primaryPriority();
            }
        }
        return best;
    }

    /** Every granted per-cause modifier, flattened. Empty when none was granted. */
    @Nonnull
    public CauseModifier[] modifiers()
    {
        int total = 0;
        for (Grant grant : grants.values()) total += grant.modifiers().length;
        if (total == 0) return CauseModifier.EMPTY_ARRAY;

        CauseModifier[] out = new CauseModifier[total];
        int offset = 0;
        for (Grant grant : grants.values())
        {
            CauseModifier[] from = grant.modifiers();
            System.arraycopy(from, 0, out, offset, from.length);
            offset += from.length;
        }
        return out;
    }

    // ======================== CONTRIBUTIONS ========================
    private void ensureFlattened()
    {
        if (flatContributions != null) return;

        int total = 0;
        for (Grant grant : grants.values()) total += grant.contributions().length;

        Contribution[] flat = new Contribution[total];
        int[] channels = new int[total];
        int[] causes = new int[total];
        int offset = 0;
        for (Grant grant : grants.values())
        {
            for (Contribution contribution : grant.contributions())
            {
                flat[offset] = contribution;
                channels[offset] = DamageChannel.getIndex(contribution.channelId());
                causes[offset] = DamageComposition.indexOf(contribution.causeId());
                offset++;
            }
        }
        this.flatChannels = channels;
        this.flatCauses = causes;
        this.flatContributions = flat;
    }

    /** Whether anything has declared what any channel's strength is made of. */
    public boolean hasContributions()
    {
        ensureFlattened();
        return flatContributions.length > 0;
    }

    /**
     * Cause to amount for everything granted that a hit delivered on {@code channelIndex} should be
     * divided by, or null when nothing applies to that channel.
     *
     * <p>Channel matching is the {@link DamageChannel} inheritance walk, so a contribution granted
     * against {@code Melee} is collected for a hit on {@code Unarmed} without either naming the other,
     * and one granted against no channel at all is collected for every hit.
     *
     * <p>A cause whose id names no loaded {@code DamageCause} is skipped rather than folded into a
     * bucket nothing can read, which is the same treatment a misspelled cause gets everywhere else.
     */
    @Nullable
    public Int2FloatMap sharesFor(int channelIndex)
    {
        ensureFlattened();
        if (flatContributions.length == 0) return null;

        Int2FloatOpenHashMap shares = null;
        for (int i = 0; i < flatContributions.length; i++)
        {
            if (flatCauses[i] == DamageComposition.ABSENT) continue;
            if (flatContributions[i].relative()) continue;
            if (!DamageChannel.matches(channelIndex, flatChannels[i])) continue;

            float amount = flatContributions[i].amount();
            if (amount == 0.0f) continue;
            if (shares == null) shares = new Int2FloatOpenHashMap(4);
            shares.addTo(flatCauses[i], amount);
        }
        return shares;
    }

    /**
     * What a hit delivered on {@code channelIndex} is WORTH, cause index to amount — the absolute
     * contributions plus the relatives resolved against their total.
     *
     * <p>The difference from {@link #sharesFor} is the relatives, and it is why there are two methods
     * rather than a flag. {@code sharesFor} answers "of a number that arrived from somewhere else, how
     * much is each cause", which is what the legacy partition path asks and where a fraction of the
     * channel has no meaning. This one answers "how hard does this fighter hit here", which is the
     * question a composed hit asks, and a relative contribution is a real part of that answer.
     *
     * <p>Relatives are resolved against the absolute total ONLY, so they never multiply each other and
     * the result does not depend on grant order.
     */
    @Nullable
    public Int2FloatMap composeFor(int channelIndex)
    {
        ensureFlattened();
        if (flatContributions.length == 0) return null;

        Int2FloatOpenHashMap parts = null;
        float absolute = 0.0f;
        for (int i = 0; i < flatContributions.length; i++)
        {
            if (flatCauses[i] == DamageComposition.ABSENT) continue;
            if (flatContributions[i].relative()) continue;
            if (!DamageChannel.matches(channelIndex, flatChannels[i])) continue;

            float amount = flatContributions[i].amount();
            if (amount == 0.0f) continue;
            if (parts == null) parts = new Int2FloatOpenHashMap(4);
            parts.addTo(flatCauses[i], amount);
            absolute += amount;
        }

        // Nothing absolute means nothing to take a fraction OF. A relative contribution on an empty
        // channel is worth zero rather than worth itself — "30% harder" said to a fighter who deals
        // nothing on this channel is 30% of nothing, and inventing a floor here would make a stance
        // into a damage source of its own.
        if (parts == null || absolute <= 0.0f) return parts;

        for (int i = 0; i < flatContributions.length; i++)
        {
            if (flatCauses[i] == DamageComposition.ABSENT) continue;
            if (!flatContributions[i].relative()) continue;
            if (!DamageChannel.matches(channelIndex, flatChannels[i])) continue;

            float fraction = flatContributions[i].amount();
            if (fraction == 0.0f) continue;
            parts.addTo(flatCauses[i], absolute * fraction);
        }
        return parts;
    }

    // ======================== MITIGATIONS ========================
    private void ensureMitigations()
    {
        if (flatMitigations != null) return;

        int total = 0;
        for (Grant grant : grants.values()) total += grant.mitigations().length;

        Mitigation[] flat = new Mitigation[total];
        int[] channels = new int[total];
        int[] causes = new int[total];
        int offset = 0;
        for (Grant grant : grants.values())
        {
            for (Mitigation mitigation : grant.mitigations())
            {
                flat[offset] = mitigation;
                channels[offset] = DamageChannel.getIndex(mitigation.channelId());
                causes[offset] = DamageComposition.indexOf(mitigation.causeId());
                offset++;
            }
        }
        this.mitigationChannels = channels;
        this.mitigationCauses = causes;
        this.flatMitigations = flat;
    }

    /** Whether anything has declared what this fighter does not take. The per-hit fast path. */
    public boolean hasMitigations()
    {
        ensureMitigations();
        return flatMitigations.length > 0;
    }

    /**
     * What is left of {@code amount} after everything granted that matches one cause on one channel.
     *
     * <p>Flat first, then the pooled fraction, matching the {@code (value + add) x mul} shape the
     * engine folds armour with and {@link DamageComposition#applyModifiers} already mirrors. Both
     * stages clamp at zero, so no amount of granting turns a hit into a heal.
     */
    public float reduceAmount(float amount, int causeIndex, int channelIndex)
    {
        ensureMitigations();
        if (amount <= 0.0f || flatMitigations.length == 0) return Math.max(0.0f, amount);

        float flat = 0.0f;
        float fraction = 0.0f;
        for (int i = 0; i < flatMitigations.length; i++)
        {
            if (!DamageComposition.inheritsFrom(causeIndex, mitigationCauses[i])) continue;
            if (!DamageChannel.matches(channelIndex, mitigationChannels[i])) continue;

            float value = flatMitigations[i].amount();
            if (value == 0.0f) continue;
            if (flatMitigations[i].relative()) fraction += value;
            else flat += value;
        }
        if (flat == 0.0f && fraction == 0.0f) return amount;
        return Math.max(0.0f, Math.max(0.0f, amount - flat) * Math.max(0.0f, 1.0f - fraction));
    }

    /**
     * How PROPORTIONALLY hardened this body is against one cause, 0 to 1 — the question "can they
     * shrug fire off", asked by something that is not a hit.
     *
     * <p>{@link #reduceAmount} is the per-hit fold and answers in points. This answers in a fraction,
     * because the callers are the ones deciding whether an effect takes hold at all: a fire build-up
     * that fills more slowly on a fire-hardened body, a readout, a threshold. Handing those
     * {@code reduceAmount} of an arbitrary unit would let a FLAT mitigation of five points read as
     * total immunity purely because the unit was one.
     *
     * <p>So only the relative grants are pooled, and the flat ones are deliberately ignored. Flat
     * armour is points off a blow; it is not a claim about how fire-proof a body is, and the two
     * answer different questions however similar they look on a damage event.
     *
     * @param channelIndex the delivery channel to scope to, or {@link DamageChannel#ABSENT} for the
     *                     channel-agnostic reading — which counts every grant naming the cause,
     *                     including channel-scoped ones, since "how fire-proof are you" is not a
     *                     question about how the fire arrives
     */
    public float resistanceOf(int causeIndex, int channelIndex)
    {
        ensureMitigations();
        if (causeIndex == DamageComposition.ABSENT || flatMitigations.length == 0) return 0.0f;

        float fraction = 0.0f;
        for (int i = 0; i < flatMitigations.length; i++)
        {
            if (!flatMitigations[i].relative()) continue;
            if (!DamageComposition.inheritsFrom(causeIndex, mitigationCauses[i])) continue;
            if (channelIndex != DamageChannel.ABSENT && !DamageChannel.matches(channelIndex, mitigationChannels[i]))
                continue;

            fraction += flatMitigations[i].amount();
        }
        return Math.min(1.0f, Math.max(0.0f, fraction));
    }

    /** {@link #resistanceOf(int, int)} on whichever entity carries a profile; 0 when none does. */
    public static float resistanceOf(@Nullable ComponentAccessor<EntityStore> accessor, @Nullable Ref<EntityStore> ref,
                                     int causeIndex, int channelIndex)
    {
        DamageProfile profile = of(accessor, ref);
        return profile != null ? profile.resistanceOf(causeIndex, channelIndex) : 0.0f;
    }

    /**
     * Reduces every part of {@code composition} in place and answers what the hit is now worth.
     *
     * <p>A hit that divided into parts is folded part by part, which is the entire reason the defence
     * half lives on the same axis as the offence half: only a per-part fold can take 35% off the
     * physical half of a reinforced punch and leave the cursed half standing.
     *
     * <p>A hit that never divided has one part by definition, the whole of it under its own primary
     * cause, and is folded as such. Most content authors tags rather than parts, so that is the
     * common path and not the exotic one.
     *
     * @param amount what the event says the hit is worth, used when nothing is amounted
     * @return the amount after mitigation, which the caller writes onto the event
     */
    public float reduce(@Nonnull DamageComposition composition, float amount)
    {
        ensureMitigations();
        if (flatMitigations.length == 0) return amount;

        int channel = composition.channel();
        float amounted = composition.totalAmount();
        if (amounted <= 0.0f) return reduceAmount(amount, composition.primaryIndex(), channel);

        // Something upstream may have re-priced the event without touching the parts, and folding a
        // stale division would quietly discard whatever it did. Bringing the parts back into step
        // first keeps their proportions, which is the half of them that is still true.
        if (amount > 0.0f && Math.abs(amounted - amount) > 0.001f * Math.max(1.0f, amount))
            composition.scaleParts(amount / amounted);

        float total = 0.0f;
        for (int causeIndex : composition.causeIndices())
        {
            float part = composition.amountOf(causeIndex);
            if (part <= 0.0f) continue;

            float reduced = reduceAmount(part, causeIndex, channel);
            if (reduced != part) composition.setPart(causeIndex, reduced);
            total += reduced;
        }
        return total;
    }

    // ======================== STRENGTH ========================
    /**
     * What {@code ref} hits for on {@code channelIndex}, as cause index to amount, or null when
     * nothing has declared anything for that channel.
     *
     * <p>Null rather than an empty map on purpose: "no declaration" and "declared zero" are different
     * answers, and only the first should let a caller fall back to whatever it did before channels
     * existed. Bare hands holding a sword genuinely read nothing on Unarmed.
     *
     * <p>The magnitude and the split both come from here, because everything that makes a blow hard
     * grants a {@link Contribution} naming a channel, a cause and an amount. A body curve, a stance, a
     * weapon, an attribute publishing its own live value are all the same kind of statement, and a
     * caller asking what a channel is worth should not have to know which of them was authored.
     *
     * <p>In particular a {@link DamageChannel} knows NOTHING about attributes. A channel says how a
     * blow was delivered; that an attribute called {@code MeleeDamage} happens to feed the Unarmed
     * channel is a fact about that attribute, stated on the attribute by a {@code "Type": "Damage"}
     * output.
     *
     * <p>Channel inheritance comes for free from {@link #composeFor}, so a contribution granted
     * against {@code Melee} is collected for a hit on {@code Unarmed} and one granted against no
     * channel at all is collected for every hit.
     */
    @Nullable
    public static Int2FloatMap strengthOf(@Nullable ComponentAccessor<EntityStore> accessor,
                                          @Nullable Ref<EntityStore> ref, int channelIndex)
    {
        if (channelIndex == DamageChannel.ABSENT) return null;

        DamageProfile profile = of(accessor, ref);
        if (profile == null) return null;

        Int2FloatMap shares = profile.composeFor(channelIndex);
        return shares == null || shares.isEmpty() ? null : shares;
    }

    /** The same reading summed, for a caller that wants the number and not the split. */
    public static float strengthTotal(@Nullable ComponentAccessor<EntityStore> accessor,
                                      @Nullable Ref<EntityStore> ref, int channelIndex)
    {
        Int2FloatMap shares = strengthOf(accessor, ref, channelIndex);
        return shares == null ? 0f : sum(shares);
    }

    /** The total of an already-read composition. */
    public static float sum(@Nonnull Int2FloatMap shares)
    {
        float total = 0f;
        for (float amount : shares.values())
        {
            if (amount > 0f) total += amount;
        }
        return total;
    }

    // ======================== COMPONENT ========================
    @Override
    public Component<EntityStore> clone()
    {
        DamageProfile copy = new DamageProfile();
        copy.grants.putAll(grants);
        return copy;
    }

    @Override
    public String toString() {
        return "DamageProfile" + grants.keySet();
    }
}
