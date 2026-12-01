package me.antir.abilityframework.data.combat;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.server.core.meta.MetaKey;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageCause;
import it.unimi.dsi.fastutil.ints.Int2FloatLinkedOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2FloatMap;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.data.combat.IDamageMetadata;
import me.antir.abilityframework.builtin.itemExtension.data.IItemExtension;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * What one hit is made of: which {@link DamageCause} assets it counts as, how much of it belongs to
 * each, and how many {@link Damage} events that should land as.
 *
 * <pre>
 * "DamageTypes": [ "Slashing", "Fire" ]                    // tags, no amounts
 * "DamageTypes": { "Type": "Fuse", "Physical": 5, "Fire": 6 }
 * "DamageTypes": { "Primary": "Fire", "Shares": { "Fire": 0.3, "Technique": 0.7 } }
 * "DamageTypes": {
 *   "Type": "Split",
 *   "Physical": 5, "Fire": 6, "Poison": 3, "CursedEnergy": 7,
 *   "Emit": [ [ "Physical", "CursedEnergy" ], "Fire", "Poison" ],
 *   "Modifiers": { "Fire": [ 1.6, "Multiply" ] }
 * }
 * </pre>
 *
 * <p>The keys of the block ARE the causes; the reserved few ({@code Type}, {@code Emit},
 * {@code Modifiers}, {@code Primary}, {@code Causes}, {@code Shares}) are read out first.
 * {@code Primary} names the cause the event reads as; left out, that is the heaviest part, or the
 * cause the hit was built with when nothing is amounted.
 *
 * <p>A cause listed with no amount is a TAG on whatever the hit already weighs; one listed with an
 * amount is a PART. Most content authors tags, because most content deals one number that happens to
 * be slashing and on fire. Parts matter when something wants to say a hit is 12 of which 7 is cursed,
 * and the usual author of that is not the ability: it is the attacker's own attribute breakdown,
 * re-partitioning a hit the ability wrote as one number (see {@code DamagePartition}).
 *
 * <h2>Shares: a division the ABILITY knows and the number it divides does not</h2>
 * A {@code Shares} block is the third kind, and it exists because the other two cannot say what a
 * fire technique is: that the blow is a third fire and two thirds technique, WHATEVER it turns
 * out to weigh. Tags cannot say it — they carry no proportion — and parts cannot either, because a
 * part is an absolute number and the weight of a levelled, charge-scaled hit is not known until the
 * verb resolves it. Writing parts there would pin the whole hit to whatever was typed in the file.
 *
 * <p>So shares are WEIGHTS, normalised against each other and spread across the amount the verb
 * actually deals — see {@link #applyShares}. {@code { "Fire": 3, "Technique": 7 }} and
 * {@code { "Fire": 0.3, "Technique": 0.7 }} are the same division, because only the ratio is
 * read.
 *
 * <p>Spreading is a DECLARATION, so {@code DamagePartition} does not run after it: the ability has
 * said how its hit divides and there is nothing left to recover from the striker's attribute
 * breakdown. That is the same rule the channel-composed path already follows and for the same
 * reason — dividing a stated division again by a reconstruction of it counts the same strength
 * twice.
 *
 * <p>{@link Emission#Fuse} lands one event carrying the whole number and every cause, with
 * the heaviest part deciding which one the client colours it by. {@link Emission#Split} lands one per
 * part, which is the engine's own shape — {@code DamageCalculator.BaseDamage} feeding
 * {@code DamageCalculatorSystems.queueDamageCalculator}. {@code Emit} groups parts in between. Fusing
 * is the default because each extra event is another pass through every reduction system and another
 * death message.
 */
public class DamageComposition implements IDamageMetadata, IItemExtension
{
    /** What {@link DamageCause#getAssetMap()} answers for a name it does not know. */
    public static final int ABSENT = Integer.MIN_VALUE;

    /** Hop budget on an {@code Inherits} walk, so a mis-authored cycle cannot hang the damage path. */
    private static final int MAX_DEPTH = 16;

    /** A cause present as a tag, carrying no amount of its own. */
    private static final float TAG = Float.NaN;

    /**
     * The typed key this rides under on a {@link Damage}. Null default, so a reader can tell
     * "untagged" from "tagged with nothing".
     */
    public static final MetaKey<DamageComposition> KEY = Damage.META_REGISTRY.registerMetaObject();

    public static final Codec<DamageComposition> CODEC = new DamageCompositionCodec();

    /** The item extension key, so a weapon can carry a default set inline. */
    public static final KeyedCodec<DamageComposition> KEYED_CODEC = new KeyedCodec<>("DamageTypes", CODEC);

    /** How many {@link Damage} events this becomes. */
    public enum Emission
    {
        /** One event carrying every cause and the whole number. The default. */
        Fuse,
        /** One event per part, or per {@code Emit} group when one is authored. */
        Split;

        public static final EnumCodec<Emission> CODEC = new EnumCodec<>(Emission.class);
    }

    /** How a per-cause modifier folds. Mirrors the engine's {@code StaticModifier.CalculationType}. */
    public enum ModifierOp
    {
        Add,
        Multiply;

        public static final EnumCodec<ModifierOp> CODEC = new EnumCodec<>(ModifierOp.class);
    }

    /**
     * A modifier aimed at one cause rather than at the hit as a whole — the attacker-side twin of
     * what the engine folds out of armour ({@code ItemArmor.getDamageEnhancementValues}). Adds
     * accumulate, multiplies accumulate into {@code 1 + Σ}, as the engine does it.
     */
    public record CauseModifier(@Nonnull String causeId, float amount, @Nonnull ModifierOp op)
    {
        public static final CauseModifier[] EMPTY_ARRAY = new CauseModifier[0];
    }

    /** One emitted event's worth: the causes it carries, its primary, and its amount. */
    public record Emitted(@Nonnull int[] causes, int primary, float amount) {}

    // ── Authored ──────────────────────────────────────────────────────────────
    // Ids rather than indices because an item or interaction asset can decode before the DamageCause
    // store has loaded. Package-private for the codec.
    String[] causeIds = new String[0];
    String[] amountedIds = new String[0];
    float[] amountValues = new float[0];
    /**
     * The {@code Shares} block: causes to RELATIVE weights, spread over whatever the hit weighs
     * rather than added to it. Held apart from {@link #amountedIds} because the two are read at
     * different times — a part is the hit's substance at decode, a share is a ratio that has nothing
     * to divide until a verb resolves an amount — and folding them into one array would make
     * "authored 7 fire" and "authored 7 parts in 10 of fire" indistinguishable.
     */
    String[] shareIds = new String[0];
    float[] shareValues = new float[0];
    String primaryCauseId;
    /**
     * HOW this hit was delivered — see {@link DamageChannel}, which is the other axis from the causes
     * above and answers a different question about the same blow.
     *
     * <p>A field rather than a {@code MetaKey} because a hit ALWAYS has exactly one channel, the same
     * way it always has exactly one cause. Optional metadata would make "no channel declared"
     * indistinguishable from "environment", and a channel-scoped defence that silently matched
     * nothing is the failure mode this whole axis exists to remove.
     */
    String channelId;
    Emission emission = Emission.Fuse;
    /**
     * Whether {@code Type} was written, as opposed to falling through to {@link Emission#Fuse}.
     *
     * <p>Only a grant needs to tell the two apart: {@code DamageProfile}'s "first grant with an
     * opinion wins" rule needs a way to have no opinion, and an unauthored default is exactly that.
     * Nothing on the dispatch path reads it — a composition always has an emission.
     */
    boolean emissionAuthored;
    String[][] emitRaw;
    CauseModifier[] modifiers = CauseModifier.EMPTY_ARRAY;

    /**
     * Causes to amounts, {@link #TAG} for a cause carrying none — one structure rather than a set
     * beside a map, so no mutation has two halves to keep in step. Insertion ordered, because
     * {@code First}/{@code Last} are author-order questions and a plain hash would answer them
     * differently from one run to the next.
     */
    private transient Int2FloatLinkedOpenHashMap parts;
    private transient int explicitPrimary = ABSENT;
    private transient int[][] emitGroups;

    /**
     * The channel interned, resolved on first ask rather than inside {@link #ensureResolved()}.
     *
     * <p>Deliberately independent of the parts resolution: {@link #setPrimaryCauseId} re-arms that by
     * nulling {@link #parts}, and a channel forced at dispatch has to survive it. Tying the two
     * together would mean a profile grant that retypes a hit also silently un-channels it.
     */
    private transient int channelIndex = ABSENT;
    private transient boolean channelResolved;

    public DamageComposition() {}

    public DamageComposition(String... causeIds) {
        this.causeIds = causeIds != null ? causeIds : new String[0];
    }

    /** Forces this class to load — and {@link #KEY} to register — before any hit is built. */
    public static void init()
    {
    }

    // ======================== RESOLUTION ========================
    /** Interns the authored ids once. Deferred because assets decode before the cause store loads. */
    private synchronized void ensureResolved()
    {
        if (parts != null) return;

        parts = new Int2FloatLinkedOpenHashMap(Math.max(2, causeIds.length + amountedIds.length));
        parts.defaultReturnValue(TAG);

        // Amounted causes first: they are the substance of the hit, and their author order is what
        // First/Last and the default grouping read.
        for (int i = 0; i < amountedIds.length; i++)
        {
            int index = indexOf(amountedIds[i]);
            if (index != ABSENT) parts.put(index, amountOf(index) + amountValues[i]);
        }
        for (String id : causeIds) tag(indexOf(id));

        // A primary outside the set would retype the hit as something it is not tagged with, so it
        // JOINS rather than overriding from outside.
        int named = indexOf(primaryCauseId);
        if (named != ABSENT)
        {
            tag(named);
            explicitPrimary = named;
        }
        emitGroups = resolveEmit();
    }

    private void tag(int causeIndex)
    {
        if (causeIndex != ABSENT && !parts.containsKey(causeIndex)) parts.put(causeIndex, TAG);
    }

    @Nullable
    private int[][] resolveEmit()
    {
        if (emitRaw == null || emitRaw.length == 0) return null;

        List<int[]> groups = new ArrayList<>(emitRaw.length);
        for (String[] group : emitRaw)
        {
            IntLinkedOpenHashSet members = new IntLinkedOpenHashSet(Math.max(2, group.length));
            for (String id : group)
            {
                int index = indexOf(id);
                if (index != ABSENT) members.add(index);
            }
            if (!members.isEmpty()) groups.add(members.toIntArray());
        }
        return groups.isEmpty() ? null : groups.toArray(int[][]::new);
    }

    // ======================== CONTENTS ========================
    /** How many causes this hit counts as, amounted or not. */
    public int size()
    {
        ensureResolved();
        return parts.size();
    }

    public boolean isEmpty()
    {
        ensureResolved();
        return parts.isEmpty();
    }

    /**
     * Whether any cause IS {@code ancestorIndex} or inherits from it — the question nearly every
     * reader wants, since a system reducing everything under {@code Physical} should catch a
     * {@code Slashing} hit without listing the leaves.
     */
    public boolean inherits(int ancestorIndex)
    {
        if (ancestorIndex == ABSENT) return false;
        ensureResolved();
        for (int causeIndex : parts.keySet())
        {
            if (inheritsFrom(causeIndex, ancestorIndex)) return true;
        }
        return false;
    }

    public boolean inherits(@Nullable String ancestorId) {
        return inherits(indexOf(ancestorId));
    }

    /**
     * Every cause this hit counts as, as a snapshot array.
     *
     * <p>A copy rather than a view, so a caller may write parts back while iterating it. That is what
     * a per-part fold needs, and {@link DamageProfile#reduce} is the reason this exists.
     */
    @Nonnull
    public int[] causeIndices()
    {
        ensureResolved();
        return parts.keySet().toIntArray();
    }

    /** The amount attributed to exactly this cause; 0 for a tag or a cause not present. */
    public float amountOf(int causeIndex)
    {
        ensureResolved();
        float amount = parts.get(causeIndex);
        return Float.isNaN(amount) ? 0.0f : amount;
    }

    /** The sum of every part. Zero when nothing is amounted. */
    public float totalAmount()
    {
        ensureResolved();
        float total = 0.0f;
        for (float amount : parts.values())
        {
            if (!Float.isNaN(amount)) total += amount;
        }
        return total;
    }

    // ======================== MUTATION ========================
    /** Adds a cause as a tag, keeping any amount it already had. */
    public void add(int causeIndex)
    {
        ensureResolved();
        tag(causeIndex);
    }

    /**
     * Adds a cause at the FRONT, which is where an unamounted composition takes its primary from — so
     * a hit nobody divided reads as the cause it was BUILT with. Keeps any amount already there.
     */
    public void addFirst(int causeIndex)
    {
        if (causeIndex == ABSENT) return;
        ensureResolved();
        parts.putAndMoveToFirst(causeIndex, parts.getOrDefault(causeIndex, TAG));
    }

    /** Sets one part outright, adding the cause if it is new. */
    public void setPart(int causeIndex, float amount)
    {
        if (causeIndex == ABSENT) return;
        ensureResolved();
        parts.put(causeIndex, amount);
    }

    /**
     * Adds to one part, adding the cause if it is new and turning a bare TAG into an amount.
     *
     * <p>What composing a hit out of several declared sources needs — two contributions naming the
     * same cause are one part worth both, and a cause the authored set already listed as a tag keeps
     * its place in the order rather than jumping to the end.
     */
    public void addPart(int causeIndex, float amount)
    {
        if (causeIndex == ABSENT || amount == 0.0f) return;
        ensureResolved();
        parts.put(causeIndex, amountOf(causeIndex) + amount);
    }

    /**
     * Establishes the hit's single part when nothing authored one — the bridge between "an ability
     * wrote one number and a cause" and everything here that works in parts. A no-op once any part
     * exists, so a composition that already says how it divides is never overwritten.
     */
    public void seed(int causeIndex, float amount)
    {
        ensureResolved();
        if (causeIndex == ABSENT || totalAmount() > 0.0f) return;
        parts.putAndMoveToFirst(causeIndex, amount);
    }

    // ======================== SHARES ========================
    /** Whether a {@code Shares} block was authored, so a caller can tell the spread path from seeding. */
    public boolean hasShares() {
        return shareIds.length > 0;
    }

    /**
     * Divides {@code total} across the authored {@code Shares}, REPLACING whatever those causes held.
     *
     * <p>The weights are normalised against their own sum, so the amount is conserved exactly however
     * the file spelled them: {@code 3/7} and {@code 0.3/0.7} divide a hit identically, and a block
     * whose numbers do not add to one is a ratio rather than a mistake. A share naming a cause the
     * store does not know is dropped from the sum as well as from the spread, so a typo costs that
     * cause its slice instead of quietly shrinking the hit.
     *
     * <p>Replacing rather than adding is what makes this safe to call on a dispatch: the parts at that
     * point are either empty or the flyweight's own, and a share block is the ability's whole statement
     * about how its hit divides.
     *
     * @return what was actually written, 0 when nothing could be — in which case the caller should
     *         fall back to {@link #seed}, exactly as it would for a composition with no shares at all
     */
    public float applyShares(float total) {
        return spreadShares(total, false);
    }

    /**
     * As {@link #applyShares}, ADDING the slices to whatever the parts already hold.
     *
     * <p>For the channel-composed path, where the striker's strength has already written parts and the
     * verb's own flat amount rides on top: that amount still divides the way the ability said it does,
     * and overwriting the strength with it would throw the fighter away.
     */
    public float addShares(float total) {
        return spreadShares(total, true);
    }

    private float spreadShares(float total, boolean add)
    {
        if (shareIds.length == 0 || total <= 0.0f) return 0.0f;
        ensureResolved();

        // Resolved first and summed first, because the denominator is what the KNOWN shares come to.
        // Summing the authored numbers instead would let an unknown cause silently eat its slice of
        // the hit and hand back less than the verb dealt.
        int[] indices = new int[shareIds.length];
        float sum = 0.0f;
        for (int i = 0; i < shareIds.length; i++)
        {
            indices[i] = indexOf(shareIds[i]);
            if (indices[i] != ABSENT && shareValues[i] > 0.0f) sum += shareValues[i];
        }
        if (sum <= 0.0f) return 0.0f;

        float written = 0.0f;
        for (int i = 0; i < indices.length; i++)
        {
            if (indices[i] == ABSENT || shareValues[i] <= 0.0f) continue;

            float slice = total * (shareValues[i] / sum);
            if (add) addPart(indices[i], slice);
            else parts.put(indices[i], slice);
            written += slice;
        }

        // CONSUMED. A ratio divides a hit once: dispatch spreads it, then the striker's modifiers
        // scale the parts it wrote, and then the same instance rides onto the event through applyTo —
        // which would spread it a second time and throw that scaling away, restoring the flat ratio.
        // Safe because nothing reaches here but a copy; the authored flyweight is never spread.
        shareIds = new String[0];
        shareValues = new float[0];
        return written;
    }

    /**
     * Moves damage between causes without changing the total — the operation the attribute breakdown
     * performs, turning a hit written as one physical number into the share the attacker's cursed
     * energy was responsible for. Clamped at what {@code from} holds, so a stale share cannot invent
     * damage or drive a part negative.
     *
     * @return how much actually moved
     */
    public float repartition(int from, int to, float amount)
    {
        if (from == ABSENT || to == ABSENT || from == to || amount <= 0.0f) return 0.0f;

        float moved = Math.min(amountOf(from), amount);
        if (moved <= 0.0f) return 0.0f;

        parts.put(from, amountOf(from) - moved);
        parts.put(to, amountOf(to) + moved);
        return moved;
    }

    /**
     * Turns every amounted part back into a bare tag, keeping the causes and their order.
     *
     * <p>For recomposing a hit whose number came from somewhere this does not believe — an engine
     * calculator whose amount is about to be replaced by the striker's channel strength. The causes
     * survive because they are still true of the blow: a sword swing is still slashing after the
     * number under it has been recalculated.
     */
    public void clearAmounts()
    {
        ensureResolved();
        for (int causeIndex : parts.keySet().toIntArray()) parts.put(causeIndex, TAG);
    }

    /**
     * Multiplies every amounted part, leaving bare tags alone.
     *
     * <p>For a weight that applies to the whole blow however it divides — a card's own multiplier, a
     * charge level. Scaling the parts rather than the total is what keeps the proportions, and a tag
     * has no amount to scale.
     */
    public void scaleParts(float scale)
    {
        ensureResolved();
        if (scale == 1.0f) return;
        for (int causeIndex : parts.keySet().toIntArray())
        {
            float amount = parts.get(causeIndex);
            if (!Float.isNaN(amount)) parts.put(causeIndex, amount * scale);
        }
    }

    /**
     * Folds {@code extra} and the authored modifiers into the parts the way the engine folds armour,
     * reaching a part when it IS the modifier's cause or inherits from it — so one aimed at
     * {@code Physical} reaches {@code Slashing}. A modifier naming a cause this hit has no part in
     * does nothing and does NOT create one: a vulnerability to fire is not a source of fire damage.
     */
    public void applyModifiers(@Nullable CauseModifier[] extra)
    {
        ensureResolved();
        CauseModifier[] all = extra == null || extra.length == 0 ? modifiers
                : modifiers.length == 0 ? extra : concat(modifiers, extra);
        if (all.length == 0) return;

        for (int causeIndex : parts.keySet().toIntArray())
        {
            if (Float.isNaN(parts.get(causeIndex))) continue;

            float add = 0.0f;
            float mul = 1.0f;
            for (CauseModifier modifier : all)
            {
                if (!inheritsFrom(causeIndex, indexOf(modifier.causeId()))) continue;
                if (modifier.op() == ModifierOp.Add) add += modifier.amount();
                else mul += modifier.amount();
            }
            if (add != 0.0f || mul != 1.0f)
                parts.put(causeIndex, Math.max(0.0f, (parts.get(causeIndex) + add) * mul));
        }
    }

    private static CauseModifier[] concat(CauseModifier[] a, CauseModifier[] b)
    {
        CauseModifier[] out = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    // ======================== EMISSION ========================
    public void setEmission(@Nonnull Emission emission) {
        this.emission = emission;
    }

    /**
     * How this should land: one entry per {@link Damage} event to dispatch.
     *
     * <p>Fusing answers with one entry carrying every cause. Splitting answers with one per group, or
     * per part when nothing is grouped, and every cause no group named keeps its own. Nothing
     * amounted cannot split — there is nothing to divide — so it fuses regardless of what it asked.
     *
     * @param total the hit's weight, used when nothing is amounted
     */
    @Nonnull
    public List<Emitted> emit(float total)
    {
        ensureResolved();
        float amounted = totalAmount();
        if (emission == Emission.Fuse || amounted <= 0.0f)
            return List.of(new Emitted(parts.keySet().toIntArray(), primaryIndex(), amounted > 0.0f ? amounted : total));

        List<Emitted> out = new ArrayList<>(Math.max(2, parts.size()));
        IntLinkedOpenHashSet claimed = new IntLinkedOpenHashSet();

        if (emitGroups != null)
        {
            for (int[] group : emitGroups)
            {
                float amount = 0.0f;
                IntLinkedOpenHashSet members = new IntLinkedOpenHashSet(group.length);
                for (int causeIndex : group)
                {
                    if (!parts.containsKey(causeIndex)) continue;
                    members.add(causeIndex);
                    claimed.add(causeIndex);
                    amount += amountOf(causeIndex);
                }
                if (members.isEmpty()) continue;
                int[] memberArray = members.toIntArray();
                out.add(new Emitted(memberArray, primaryOf(memberArray), amount));
            }
        }

        // Everything the grouping did not speak for lands on its own, which is also the whole answer
        // when nothing was grouped at all. A bare tag rides whichever event claimed it, never its own.
        for (Int2FloatMap.Entry entry : parts.int2FloatEntrySet())
        {
            int causeIndex = entry.getIntKey();
            if (claimed.contains(causeIndex) || Float.isNaN(entry.getFloatValue())) continue;
            out.add(new Emitted(new int[] { causeIndex }, causeIndex, entry.getFloatValue()));
        }
        return out.isEmpty() ? List.of(new Emitted(parts.keySet().toIntArray(), primaryIndex(), 0.0f)) : out;
    }

    // ======================== PRIMARY ========================
    /**
     * The cause that becomes the event's {@code damageCauseIndex}, or {@link #ABSENT} when nothing is
     * tagged — in which case the caller leaves the event's own cause as it found it.
     */
    public int primaryIndex()
    {
        ensureResolved();
        return parts.isEmpty() ? ABSENT : primaryOf(parts.keySet().toIntArray());
    }

    /**
     * {@link #primaryIndex} over one group rather than the whole set: the authored primary if it is
     * in the group, else the heaviest part, else the first cause.
     *
     * <p>This replaced an enum of selection policies (leaf-most in the Inherits chain, family root,
     * first, last). Only two of them ever earned their keep and they compose: the heaviest part is
     * what makes a mostly-cursed punch read as cursed, and the first cause is what a hit was BUILT
     * with, which is the right answer when nothing is amounted. A tag set that wants a different
     * flavour on the number names it — {@code "Primary": "Fire"} — rather than hoping a depth walk
     * guesses the same thing.
     */
    private int primaryOf(@Nonnull int[] group)
    {
        if (group.length == 0) return ABSENT;

        int heaviest = ABSENT;
        float bestAmount = 0.0f;
        for (int causeIndex : group)
        {
            if (causeIndex == explicitPrimary) return explicitPrimary;

            float amount = amountOf(causeIndex);
            if (amount > bestAmount)
            {
                heaviest = causeIndex;
                bestAmount = amount;
            }
        }
        return heaviest != ABSENT ? heaviest : group[0];
    }

    /**
     * Names the primary outright — the code-side of authoring
     * {@code "Primary": "Slashing"}. Re-arms resolution, so call it before anything else on a
     * code-built composition and never on one riding a live event.
     */
    public void setPrimaryCauseId(@Nullable String causeId)
    {
        this.primaryCauseId = causeId;
        this.explicitPrimary = ABSENT;
        this.parts = null;
    }

    /**
     * Names the primary on a composition that has ALREADY been divided, joining the cause if it is
     * not present yet.
     *
     * <p>The difference from {@link #setPrimaryCauseId} is the whole reason this exists:
     * that one re-arms resolution, which rebuilds {@link #parts} from the AUTHORED ids — correct on
     * a flyweight nobody has touched, and destructive on a hit that {@link #seed} and a share
     * partition have just written parts onto, since neither of those is authored anywhere. Every
     * runtime caller wants this one.
     *
     * <p>Whoever forces a primary is saying what the hit READS as, not what it is made of, so the
     * amounts are left exactly as they stand. Forcing a cause the hit has no part in still works and
     * is meaningful — the cause joins as a tag, and a bare tag is how "this counts as blood" is
     * spelled for a blow that happens to have divided entirely into something else.
     */
    public void forcePrimary(int causeIndex)
    {
        if (causeIndex == ABSENT) return;
        ensureResolved();
        tag(causeIndex);
        this.explicitPrimary = causeIndex;
        this.primaryCauseId = idOf(causeIndex);
    }

    // ======================== AUTHORED READBACK ========================
    /**
     * The emission as authored — for a reader that wants to pass a decoded block on rather than
     * apply it, which is what {@code DamageProfile}'s granting verb does.
     */
    @Nonnull
    public Emission emission() {
        return emission;
    }

    // ======================== COMPOSING FROM A STRIKER ========================
    /**
     * Writes a channel's strength onto this as its parts, scaled by {@code scale}.
     *
     * <p>The parts are ADDED rather than repartitioned, because this IS where the hit's number comes
     * from and there is nothing to divide out of. A cause already carried as a bare tag keeps its
     * place in the order and gains an amount.
     *
     * @return the total written, so a caller can tell an empty channel from a zero one
     */
    public float addParts(@Nonnull Int2FloatMap shares, float scale)
    {
        float total = 0f;
        for (Int2FloatMap.Entry entry : shares.int2FloatEntrySet())
        {
            float amount = entry.getFloatValue() * scale;
            if (amount <= 0f) continue;
            addPart(entry.getIntKey(), amount);
            total += amount;
        }
        return total;
    }

    /**
     * Makes a live hit worth its striker's strength on the channel this is already tagged with.
     *
     * <p>The counterpart of what {@code CastDamage.dispatch} does for an ability verb, for the one
     * path that cannot reach dispatch at all: an interaction's events are built and invoked inside a
     * private method of the engine's own {@code DamageEntityInteraction}, so the earliest anything can
     * reach them is a damage system, and this is what that system calls.
     *
     * <p>The engine's calculator amount is REPLACED rather than added to. A weapon's base damage is
     * already part of what the Weapon channel comes to (it reaches the channel through the tool
     * attribute), so adding the two would pay for the blade twice. {@code scale} is the move's own
     * weight, the interaction's answer to a card's {@code @cardMult}.
     *
     * <p>Does nothing when the hit has no channel or its striker has no declared strength on it,
     * which leaves every interaction that has not opted in dealing exactly what it dealt before.
     *
     * @return whether the hit was recomposed
     */
    public boolean composeFrom(@Nonnull Damage damage, @Nullable ComponentAccessor<EntityStore> accessor,
                               @Nullable Ref<EntityStore> attacker, float scale)
    {
        int channel = channel();
        if (channel == DamageChannel.ABSENT || scale <= 0f) return false;

        Ref<EntityStore> striker = attacker != null && attacker.isValid() ? attacker : null;
        Int2FloatMap strength = DamageProfile.strengthOf(accessor, striker, channel);
        if (strength == null) return false;

        clearAmounts();
        float total = addParts(strength, scale);
        if (total <= 0f) return false;

        damage.setAmount(total);

        // The striker's own claim about what a blow on this channel reads as, then whatever the parts
        // say if nobody claimed. Same order and same precedence dispatch uses.
        DamageProfile profile = DamageProfile.of(accessor, striker);
        String typed = profile != null ? profile.primaryCauseId(channel) : null;
        if (typed != null) forcePrimary(indexOf(typed));

        int primary = primaryIndex();
        if (primary != ABSENT) damage.setDamageCauseIndex(primary);
        return true;
    }

    // ======================== CHANNEL ========================
    /**
     * The delivery channel's dense index, or {@link #ABSENT} when the hit declared none.
     *
     * <p>{@link DamageChannel#ABSENT} and this share a value, so a caller may hand the answer
     * straight to {@link DamageChannel#matches} without translating.
     */
    public int channel()
    {
        if (!channelResolved)
        {
            channelIndex = DamageChannel.getIndex(channelId);
            channelResolved = true;
        }
        return channelIndex;
    }

    /** The channel as authored, for a reader passing a decoded block on rather than resolving it. */
    @Nullable
    public String channelId() {
        return channelId;
    }

    /**
     * Stamps the channel on a composition at dispatch, by index.
     *
     * <p>The runtime counterpart of authoring {@code "Channel"}, and the one every dispatch path uses:
     * a card bundle, an interaction through {@code InteractionDamageHandoff} and a technique all KNOW how they
     * delivered, so none of them should have to spell it as text and none of them can forget.
     */
    public void forceChannel(int channelIndex)
    {
        this.channelIndex = channelIndex;
        this.channelId = DamageChannel.idOf(channelIndex);
        this.channelResolved = true;
    }

    /** Stamps the channel by id, for code building a composition before the channel store has loaded. */
    public void setChannelId(@Nullable String channelId)
    {
        this.channelId = channelId;
        this.channelResolved = false;
    }

    /** The authored {@code Primary}, or null when none was named. */
    @Nullable
    public String primaryCauseId() {
        return primaryCauseId;
    }

    /** The authored per-cause modifiers; empty when none were written. */
    @Nonnull
    public CauseModifier[] modifiers() {
        return modifiers;
    }

    /** Whether {@code Type} was authored at all, as opposed to defaulting to {@link Emission#Fuse}. */
    public boolean hasAuthoredEmission() {
        return emissionAuthored;
    }

    // ======================== TAXONOMY ========================
    /** The asset index for an id, or {@link #ABSENT} — including before the store has loaded. */
    public static int indexOf(@Nullable String causeId)
    {
        if (causeId == null || causeId.isEmpty()) return ABSENT;
        var map = DamageCause.getAssetMap();
        return map == null ? ABSENT : map.getIndex(causeId);
    }

    /** The asset id for an index, or null. */
    @Nullable
    public static String idOf(int causeIndex)
    {
        var map = DamageCause.getAssetMap();
        DamageCause cause = map == null || causeIndex == ABSENT ? null : map.getAsset(causeIndex);
        return cause != null ? cause.getId() : null;
    }

    /** Whether {@code causeIndex} IS {@code ancestorIndex} or inherits from it. */
    public static boolean inheritsFrom(int causeIndex, int ancestorIndex)
    {
        if (causeIndex == ABSENT || ancestorIndex == ABSENT) return false;
        if (causeIndex == ancestorIndex) return true;

        var map = DamageCause.getAssetMap();
        if (map == null) return false;

        DamageCause cause = map.getAsset(causeIndex);
        for (int hops = 0; cause != null && hops < MAX_DEPTH; hops++)
        {
            String parent = cause.getInherits();
            if (parent == null || parent.isEmpty()) return false;
            if (map.getIndex(parent) == ancestorIndex) return true;
            cause = map.getAsset(parent);
        }
        return false;
    }

    // ======================== LOAD-TIME CHECKS ========================
    /** Whether nothing at all was authored — checked without resolving, for a compiler. */
    public boolean isAuthoredEmpty()
    {
        return causeIds.length == 0 && amountedIds.length == 0 && shareIds.length == 0
            && modifiers.length == 0 && (primaryCauseId == null || primaryCauseId.isEmpty());
    }

    /**
     * Authored ids naming no {@link DamageCause}. Resolution itself is lazy and forgiving, because an
     * item asset legitimately decodes before the cause store exists, but an ability compiling at link
     * time should fail against the line that misspelled something.
     */
    @Nonnull
    public List<String> unknownCauseIds()
    {
        List<String> unknown = new ArrayList<>(0);
        for (String id : amountedIds) if (indexOf(id) == ABSENT) unknown.add(id);
        for (String id : shareIds) if (indexOf(id) == ABSENT) unknown.add(id);
        for (String id : causeIds) if (indexOf(id) == ABSENT) unknown.add(id);
        if (primaryCauseId != null && !primaryCauseId.isEmpty() && indexOf(primaryCauseId) == ABSENT)
            unknown.add(primaryCauseId);
        if (emitRaw != null)
            for (String[] group : emitRaw) for (String id : group) if (indexOf(id) == ABSENT) unknown.add(id);
        for (CauseModifier modifier : modifiers)
            if (indexOf(modifier.causeId()) == ABSENT) unknown.add(modifier.causeId());
        return unknown;
    }

    // ======================== STAMPING ========================
    /**
     * Fuses this onto {@code damage} and retypes the event to the resulting primary.
     *
     * <p>The cause the event was built with joins FIRST — it is real information about the hit, and
     * dropping it would make a Fire-tagged sword swing stop being Slashing. When the event already
     * carries a composition, this one merges INTO it and that one's policy decides the primary.
     */
    public void applyTo(@Nonnull Damage damage)
    {
        ensureResolved();
        // A channel counts as something to say. An interaction or item that declares only how it
        // delivers ("Channel": "Weapon") authors no causes and no modifiers, and bailing here on the
        // old two-part test would drop it silently — which is the whole failure mode the channel axis
        // exists to stop being possible.
        if (parts.isEmpty() && !hasShares() && modifiers.length == 0 && channel() == ABSENT) return;

        // Shares only mean something once there is a number to divide, and on this path that number
        // is the event's — an item extension saying "a swing with this is a third fire" has no other
        // amount to be about. Spread on a copy before anything else, so the same division reaches the
        // event whether this is the first composition on it or joins one already there. A hit that
        // reached here through dispatch has already been spread and consumed its shares, so this is a
        // no-op for it.
        DamageComposition incoming = this;
        if (hasShares())
        {
            incoming = copy();
            incoming.applyShares(damage.getAmount());
        }

        DamageComposition onEvent = damage.getIfPresentMetaObject(KEY);
        if (onEvent == null)
        {
            // Authored instances are shared flyweights (one per asset), so the event gets its own.
            onEvent = incoming != this ? incoming : copy();
            onEvent.addFirst(damage.getDamageCauseIndex());
            IDamageMetadata.stamp(damage, onEvent);
        }
        else onEvent.mergeFrom(incoming);

        int resolvedPrimary = onEvent.primaryIndex();
        if (resolvedPrimary != ABSENT) damage.setDamageCauseIndex(resolvedPrimary);
    }

    /** The composition on a hit, or null when nothing tagged it. */
    @Nullable
    public static DamageComposition on(@Nonnull Damage damage) {
        return damage.getIfPresentMetaObject(KEY);
    }

    /** Whether a hit is tagged with {@code causeId} or anything inheriting from it. */
    public static boolean tagged(@Nonnull Damage damage, @Nullable String causeId)
    {
        DamageComposition types = on(damage);
        return types != null && types.inherits(causeId);
    }

    // ======================== IDamageMetadata ========================
    @Override
    public MetaKey<? extends IDamageMetadata> key() {
        return KEY;
    }

    @Override
    public DamageComposition copy()
    {
        ensureResolved();
        DamageComposition copy = new DamageComposition();
        copy.causeIds = causeIds;
        copy.amountedIds = amountedIds;
        copy.amountValues = amountValues;
        copy.shareIds = shareIds;
        copy.shareValues = shareValues;
        copy.primaryCauseId = primaryCauseId;
        copy.channelId = channelId;
        copy.channelIndex = channelIndex;
        copy.channelResolved = channelResolved;
        copy.emission = emission;
        copy.emissionAuthored = emissionAuthored;
        copy.emitRaw = emitRaw;
        copy.modifiers = modifiers;
        copy.explicitPrimary = explicitPrimary;
        copy.emitGroups = emitGroups;
        copy.parts = new Int2FloatLinkedOpenHashMap(parts);
        copy.parts.defaultReturnValue(TAG);
        return copy;
    }

    /**
     * Unions {@code other} in at the end of this order, summing any parts they share. {@code this} is
     * the higher-precedence source, so its explicit primary and {@link Emission} stand — a weapon's tags join an ability's hit without the weapon deciding what
     * the hit reads as or how many events it becomes.
     */
    @Override
    public void mergeFrom(IDamageMetadata other)
    {
        if (!(other instanceof DamageComposition incoming)) return;
        ensureResolved();
        incoming.ensureResolved();

        // READ only: incoming may be a shared item or asset flyweight.
        for (Int2FloatMap.Entry entry : incoming.parts.int2FloatEntrySet())
        {
            int causeIndex = entry.getIntKey();
            float amount = entry.getFloatValue();
            if (Float.isNaN(amount)) tag(causeIndex);
            else parts.put(causeIndex, amountOf(causeIndex) + amount);
        }
        if (incoming.modifiers.length > 0)
            modifiers = modifiers.length == 0 ? incoming.modifiers : concat(modifiers, incoming.modifiers);
        if (emitGroups == null && incoming.emitGroups != null)
        {
            emitRaw = incoming.emitRaw;
            emitGroups = incoming.emitGroups;
        }
        // First writer wins, matching the emit-group rule above it. The precedence chain is
        // ability, then interaction, then held item, and the more specific one runs FIRST — so an
        // ability that named its channel is not overruled by the sword that happens to be in hand.
        if (channel() == ABSENT && incoming.channel() != ABSENT) forceChannel(incoming.channel());
    }

    @Override
    public String toString()
    {
        ensureResolved();
        StringBuilder out = new StringBuilder("DamageTypes")
                .append(emission == Emission.Split ? "(split)[" : "(fuse)[");
        boolean first = true;
        for (Int2FloatMap.Entry entry : parts.int2FloatEntrySet())
        {
            if (!first) out.append(", ");
            first = false;
            out.append(idOf(entry.getIntKey()));
            if (!Float.isNaN(entry.getFloatValue())) out.append('=').append(entry.getFloatValue());
        }
        return out.append("]{primary=").append(idOf(primaryIndex())).append('}').toString();
    }
}
