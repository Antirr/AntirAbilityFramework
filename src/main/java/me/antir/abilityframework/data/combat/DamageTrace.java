package me.antir.abilityframework.data.combat;

import com.hypixel.hytale.server.core.meta.MetaKey;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * A per-hit LEDGER of everything the damage pipeline did to one {@link Damage} event, recorded while
 * {@code /aaf debug} is on and printed once by {@code DamageTraceReportSystem} just before the
 * engine applies the hit.
 *
 * <p>The problem this solves: damage passes through a dozen independent systems — pre-fold
 * {@link DamageModifiers} contributors, the fold itself, then post-fold systems that rewrite the
 * amount directly — and when a hit lands for an unexpected number there is no way to see WHICH stage
 * is responsible. Each stage records its own contribution here, so the report reads as an audit
 * trail rather than a final number.
 *
 * <h2>Recording from a stage</h2>
 * <pre>{@code
 * // mutate + record in one call (creates the accumulator, like getMetaObject would)
 * DamageTrace.multiply(damage, "CER guard", gapMult);
 * DamageTrace.addFlat(damage, "Cursed tool", flat);
 *
 * // record only — for stages that do their own accumulator handling (null checks, batching)
 * DamageTrace.recordMultiply(damage, "Black Flash", BF_MULT);
 *
 * // post-fold stages that rewrite the amount directly
 * DamageTrace.setAmount(damage, "Grade defence", damage.getAmount() * factor);
 *
 * // anything that is not an arithmetic change (a skip, a gate, a cancellation)
 * DamageTrace.cancel(damage, "Limb router", "no limb could take the hit");
 * if (DamageTrace.on()) DamageTrace.note(damage, "CER guard", "sure-hit -> bypassed");
 * }</pre>
 *
 * <p><b>Cost when debug is off:</b> nil. The mutating helpers still mutate but skip the record, and
 * nothing allocates — {@link #KEY} is only ever materialised inside an {@link #on()} guard. Only
 * {@link #note} takes a pre-built String, so guard THAT call site with {@link #on()} if the text is
 * concatenated.
 */
public final class DamageTrace
{
    /** Metadata key for the per-event ledger. Only materialised while debug is on. */
    public static final MetaKey<DamageTrace> KEY = Damage.META_REGISTRY.registerMetaObject(d -> new DamageTrace());

    /** What a stage did to the amount. */
    public enum Op
    {
        /** Contributed into the additive bucket (may be negative). */
        FLAT,
        /** Contributed into the multiplicative bucket. */
        MULT,
        /** Contributed attacker-side armour penetration. */
        PENETRATION,
        /** Rewrote the amount directly (post-fold stages). */
        SET,
        /** The {@link DamageModifiers} fold collapsing the buckets. */
        FOLD,
        /** Cancelled the event outright. */
        CANCEL,
        /** Said something about a decision without changing the amount. */
        NOTE
    }

    /**
     * One line of the ledger. {@code value} is the contribution (factor / flat / new amount);
     * {@code before}/{@code after} are only meaningful for {@link Op#SET} and {@link Op#FOLD}.
     */
    public record Entry(@Nonnull String stage, @Nonnull Op op, float value, float before, float after, @Nullable String note) {}

    private final List<Entry> entries = new ArrayList<>(8);

    public DamageTrace() {}

    private static volatile boolean recording;

    /** Whether the pipeline should be recording at all — the single {@code /aaf debug} switch. */
    public static boolean on() {
        return recording;
    }

    /**
     * Flips the switch. Lives here rather than on {@code AbilityDebug} because the damage pipeline
     * is framework-wide and the ability generations are not: the ledger has to record a hit built by
     * gen-4, by an item default or by plain Java, none of which can see a gen-3 debug flag.
     * {@code AbilityDebug} delegates to this, so {@code /aaf debug} still drives both it and the
     * engine's own selector visuals from one place.
     */
    public static void setRecording(boolean on) {
        recording = on;
    }

    @Nonnull
    public List<Entry> getEntries() {
        return entries;
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    // ======================== MUTATE + RECORD ========================
    /** Contributes a multiplier into {@link DamageModifiers} and records it. */
    public static void multiply(@Nonnull Damage damage, @Nonnull String stage, float factor)
    {
        damage.getMetaObject(DamageModifiers.KEY).multiply(factor);
        recordMultiply(damage, stage, factor);
    }

    /** Contributes a flat amount into {@link DamageModifiers} and records it. */
    public static void addFlat(@Nonnull Damage damage, @Nonnull String stage, float amount)
    {
        damage.getMetaObject(DamageModifiers.KEY).addFlat(amount);
        recordFlat(damage, stage, amount);
    }

    /** Contributes penetration into {@link DamageModifiers} and records it. */
    public static void addPenetration(@Nonnull Damage damage, @Nonnull String stage, float amount)
    {
        damage.getMetaObject(DamageModifiers.KEY).addPenetration(amount);
        add(damage, stage, Op.PENETRATION, amount, 0f, 0f, null);
    }

    /** Rewrites the amount directly (post-fold stages) and records the before/after. */
    public static void setAmount(@Nonnull Damage damage, @Nonnull String stage, float amount)
    {
        float before = damage.getAmount();
        damage.setAmount(amount);
        add(damage, stage, Op.SET, amount, before, damage.getAmount(), null);
    }

    /** Cancels the event and records why. */
    public static void cancel(@Nonnull Damage damage, @Nonnull String stage, @Nullable String reason)
    {
        damage.setCancelled(true);
        add(damage, stage, Op.CANCEL, 0f, damage.getAmount(), 0f, reason);
    }

    // ======================== RECORD ONLY ========================
    // For stages that keep their own accumulator handling — a null-guarded getIfPresentMetaObject,
    // a batched read-modify-write — and only want the ledger line.

    public static void recordMultiply(@Nonnull Damage damage, @Nonnull String stage, float factor) {
        add(damage, stage, Op.MULT, factor, 0f, 0f, null);
    }

    public static void recordFlat(@Nonnull Damage damage, @Nonnull String stage, float amount) {
        add(damage, stage, Op.FLAT, amount, 0f, 0f, null);
    }

    /**
     * Records whatever a BLACK-BOX contributor just did to the accumulator, by diffing it — for
     * {@code IDamageMetadata.contribute} and anything else that is handed the buckets and writes
     * whichever it likes. Snapshot the three fields, call the contributor, then call this.
     *
     * <p>The stage name is derived from {@code source}'s class, so a hit lists every descriptor that
     * touched it by name. Nothing is derived (or allocated) while debug is off.
     */
    public static void recordDelta(@Nonnull Damage damage, @Nonnull String prefix, @Nullable Object source,
                                   @Nonnull DamageModifiers mods, float flatBefore, float multBefore, float penBefore)
    {
        if (!on()) return;
        String stage = source != null ? prefix + ':' + source.getClass().getSimpleName() : prefix;
        if (mods.flatBonus != flatBefore) recordFlat(damage, stage, mods.flatBonus - flatBefore);
        if (mods.multiplier != multBefore) recordMultiply(damage, stage, multBefore != 0f ? mods.multiplier / multBefore : mods.multiplier);
        if (mods.penetration != penBefore) add(damage, stage, Op.PENETRATION, mods.penetration - penBefore, 0f, 0f, null);
    }

    /** Records the fold collapsing the buckets: {@code (base + flat) x mult -> result}. */
    public static void recordFold(@Nonnull Damage damage, float base, float flat, float mult, float result)
    {
        if (!on()) return;
        // before = the BASE, not base+flat: the report reads the first before-value as the amount
        // the whole pipeline started from. The arithmetic itself is spelled out in the note.
        damage.getMetaObject(KEY).entries.add(new Entry("fold", Op.FOLD, mult, base, result,
                String.format("(%.2f + %.2f) x %.3f", base, flat, mult)));
    }

    /**
     * Records a decision that did NOT change the amount — a gate that let the hit through, a stage
     * that skipped itself. Takes a built String, so guard the call site with {@link #on()} when the
     * text is concatenated.
     */
    public static void note(@Nonnull Damage damage, @Nonnull String stage, @Nonnull String note) {
        add(damage, stage, Op.NOTE, 0f, 0f, 0f, note);
    }

    private static void add(@Nonnull Damage damage, @Nonnull String stage, @Nonnull Op op,
                            float value, float before, float after, @Nullable String note)
    {
        if (!on()) return;
        damage.getMetaObject(KEY).entries.add(new Entry(stage, op, value, before, after, note));
    }

    /** One ledger line, formatted for chat/log. */
    @Nonnull
    public static String format(@Nonnull Entry entry)
    {
        String body = switch (entry.op())
        {
            case FLAT -> String.format("%+.2f flat", entry.value());
            case MULT -> String.format("x%.3f", entry.value());
            case PENETRATION -> String.format("%+.2f penetration", entry.value());
            case SET -> String.format("%.2f -> %.2f (direct)", entry.before(), entry.after());
            case FOLD -> String.format("-> %.2f", entry.after());
            case CANCEL -> "CANCELLED";
            case NOTE -> "";
        };
        String note = entry.note() != null ? (body.isEmpty() ? entry.note() : "  " + entry.note()) : "";
        return String.format("  %-24s %s%s", entry.stage(), body, note);
    }

    /**
     * No-op touch that forces this class to load (and thus its {@link #KEY} to register) at a
     * controlled point during plugin setup, before any {@link Damage} event is built.
     */
    public static void init()
    {
    }
}
