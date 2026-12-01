package me.antir.abilityframework.builtin.ability.builtin.witness.data;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.builtin.witness.Witnessing;
import me.antir.abilityframework.builtin.ability.components.markers.IMarker;
import me.antir.abilityframework.builtin.ability.components.markers.MarkerSuppression;
import me.antir.abilityframework.data.Tags;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.UUID;
import java.util.function.Function;

/**
 * One hidden requirement: be on the receiving end of an ability in a given way, and the handler runs.
 *
 * <ul>
 * <li>Built fluently, then registered via {@link Witnessing#register}; do not mutate it afterwards,
 *     since the sighting path reads it unsynchronised.</li>
 * <li>Only {@link #name()} is persisted; {@link #abilityId()} is an interned index that shifts
 *     between sessions.</li>
 * </ul>
 *
 * <pre>{@code
 * Witnessing.register(WitnessRule.of("Survived_Blade_Shrine", shrineAbilityId)
 *     .kind(WitnessKind.STUDY)
 *     .whileCarrying(shrineMarkerType)
 *     .requiredSeconds(10.0f)
 *     .graceSeconds(1.0f)
 *     .clearOnDeath(true)
 *     .onComplete((store, commands, observer, rule) -> grantHiddenUnlock(observer)));
 * }</pre>
 *
 * <p>Two dials turn a sighting into a slower lesson than raw exposure: {@link #passiveSeconds} keeps
 * an opened study filling on its own (reflection), and {@link #reportEvery} reports its progress
 * bands to {@link Witnessing#listenProgress} so the observer can be told how far along they are.
 */
public final class WitnessRule
{
    /** The engine's fixed tick rate, used by the {@code *Seconds} setters. */
    private static final int TPS = 30;

    /** {@link #graceTicks()} sentinel: the study never lapses. */
    public static final int NEVER_LAPSES = -1;

    /** {@link #abilityId()} for a tag-filter rule. */
    public static final int NO_ABILITY = -1;

    @Nonnull
    private final String name;
    private final int abilityId;
    @Nonnull
    private final Tags tags;

    @Nonnull
    private WitnessKind kind = WitnessKind.GLIMPSE;
    private int sources = WitnessSource.ANY;

    private int requiredTicks = 10 * TPS;
    private int requiredCount = 3;
    private int graceTicks = TPS;
    private int repeatCooldownTicks = 2 * TPS;
    private int decayPerTick = 1;

    private boolean perCaster;
    private boolean persistProgress;
    private boolean clearOnDeath = true;

    private int passiveTicks;
    private int reportStep;
    private boolean ignoreOwn;

    @Nullable
    private ComponentType<EntityStore, ?> presenceType;
    @Nullable
    private Function<Component<EntityStore>, UUID> presenceOwner;

    @Nullable
    private String suppressedBy;

    @Nonnull
    private Witnessing.Completion onComplete = Witnessing.Completion.NONE;

    private WitnessRule(@Nonnull String name, int abilityId, @Nonnull Tags tags)
    {
        this.name = name;
        this.abilityId = abilityId;
        this.tags = tags;
    }

    /** {@code abilityId} is the interned ability index, as {@code AbilityCast.abilityId} carries. */
    public static WitnessRule of(@Nonnull String name, int abilityId)
    {
        if (name.isEmpty()) throw new IllegalArgumentException("a witness rule needs a name");
        return new WitnessRule(name, abilityId, Tags.EMPTY);
    }

    /**
     * A rule about every ability carrying ALL of {@code tags} (e.g. {@code arcane.class.domain} plus
     * {@code arcane.type.barrier}). Dotted tags carry their ancestry, so a parent tag matches every
     * ability under it. Resolved to rows at registration and on each ability compile.
     */
    public static WitnessRule ofTagged(@Nonnull String name, @Nonnull String... tags)
    {
        if (name.isEmpty()) throw new IllegalArgumentException("a witness rule needs a name");
        Tags filter = Tags.of(tags);
        if (filter.isEmpty()) throw new IllegalArgumentException("a tagged witness rule needs at least one tag");
        return new WitnessRule(name, NO_ABILITY, filter);
    }

    // ======================== SHAPE ========================
    public WitnessRule kind(@Nonnull WitnessKind kind)
    {
        this.kind = kind;
        return this;
    }

    /** Which sighting kinds count. Defaults to all. */
    public WitnessRule sources(WitnessSource... sources)
    {
        this.sources = WitnessSource.mask(sources);
        return this;
    }

    /** {@link WitnessKind#STUDY}: how long unbroken exposure must run. */
    public WitnessRule requiredSeconds(float seconds)
    {
        this.requiredTicks = ticks(seconds);
        return this;
    }

    /** {@link WitnessKind#TALLY}: distinct sightings needed. */
    public WitnessRule requiredCount(int count)
    {
        this.requiredCount = Math.max(1, count);
        return this;
    }

    /**
     * How long a study survives without a fresh sighting before it decays. Keep it non-zero: sources
     * that report every other tick could never hold a study open. Negative means
     * {@link #NEVER_LAPSES} (usual for a TALLY).
     */
    public WitnessRule graceSeconds(float seconds)
    {
        this.graceTicks = seconds < 0.0f ? NEVER_LAPSES : ticks(seconds);
        return this;
    }

    public WitnessRule graceTicks(int ticks)
    {
        this.graceTicks = ticks < 0 ? NEVER_LAPSES : ticks;
        return this;
    }

    /** {@link WitnessKind#TALLY}: minimum gap between two sightings that both count. */
    public WitnessRule repeatCooldownSeconds(float seconds)
    {
        this.repeatCooldownTicks = ticks(seconds);
        return this;
    }

    /** Progress lost per tick once lapsed. 0 holds progress indefinitely. */
    public WitnessRule decayPerTick(int perTick)
    {
        this.decayPerTick = Math.max(0, perTick);
        return this;
    }

    /** Lapsing wipes progress at once. */
    public WitnessRule resetOnLapse()
    {
        this.decayPerTick = Integer.MAX_VALUE;
        return this;
    }

    // ======================== PRESENCE FEED ========================
    /**
     * Every tick the observer carries a {@code type} component counts as a sighting. Any existing
     * component works unchanged; {@code Witnessing.register} installs one shared feed per type.
     * Adds {@link WitnessSource#PRESENCE} to {@link #sources()}.
     */
    public <T extends Component<EntityStore>> WitnessRule whileCarrying(@Nonnull ComponentType<EntityStore, T> type) {
        return whileCarrying(type, null);
    }

    /**
     * @param owner who the component came from, read only by a {@link #perCaster()} rule. Null falls
     *              back to an {@link IMarker}'s {@code markerUuid()}, else no owner.
     */
    @SuppressWarnings("unchecked")
    public <T extends Component<EntityStore>> WitnessRule whileCarrying(@Nonnull ComponentType<EntityStore, T> type,
                                                                       @Nullable Function<T, UUID> owner)
    {
        this.presenceType = type;
        // Safe: the feed for this type only ever passes a T.
        this.presenceOwner = (Function<Component<EntityStore>, UUID>) owner;
        this.sources |= WitnessSource.PRESENCE.bit();
        return this;
    }

    /**
     * A marker name whose {@link MarkerSuppression} entry pauses the presence feed: a ward can veto a
     * mark without detaching it, and the holder should not be credited meanwhile. Named explicitly
     * because {@code IMarker} does not report its attach name. Presence path only.
     */
    public WitnessRule unlessSuppressed(@Nullable String markerName)
    {
        this.suppressedBy = markerName != null && !markerName.isEmpty() ? markerName : null;
        return this;
    }

    /**
     * Skips a carrier whose own UUID is the carried component's owner ({@link #ownerOf}), so standing
     * inside your own area teaches you nothing. For marks that also land on their caster, where no
     * suppression key exists to say so. Presence path only.
     */
    public WitnessRule ignoreOwn()
    {
        this.ignoreOwn = true;
        return this;
    }

    // ======================== REFLECTION ========================
    /**
     * {@link WitnessKind#STUDY}: once a study is OPEN, it also fills on its own, reaching the target
     * from zero in this many seconds of the observer being in the world, exposure or not. Stacks with
     * exposure, so every second spent under the source still counts in full on top.
     *
     * <p>A first sighting is what opens the study, so nobody reflects on something they never saw. A
     * study restored dormant from disk reflects too: dormancy only pauses exposure. Pair it with
     * {@code decayPerTick(0)}; a decaying study that lapses to zero is dropped and stops reflecting.
     * 0 (the default) turns it off.
     */
    public WitnessRule passiveSeconds(float seconds)
    {
        this.passiveTicks = ticks(seconds);
        return this;
    }

    /**
     * Reports progress to {@link Witnessing#listenProgress} each time a study crosses a multiple of
     * this many percent, short of completion (which fires its own handler). 0 (the default) reports
     * nothing.
     */
    public WitnessRule reportEvery(int percent)
    {
        this.reportStep = Math.max(0, Math.min(100, percent));
        return this;
    }

    // ======================== SCOPE AND LIFETIME ========================
    /** Separate studies per caster; sightings from different casters never pool. */
    public WitnessRule perCaster(boolean value)
    {
        this.perCaster = value;
        return this;
    }

    /** Whether in-flight progress survives a relog (restored dormant). Completions always do. */
    public WitnessRule persistProgress(boolean value)
    {
        this.persistProgress = value;
        return this;
    }

    /** Whether dying wipes in-flight progress. Default true. Completions are never touched. */
    public WitnessRule clearOnDeath(boolean value)
    {
        this.clearOnDeath = value;
        return this;
    }

    /** The host's payout when the requirement is met. */
    public WitnessRule onComplete(@Nonnull Witnessing.Completion handler)
    {
        this.onComplete = handler;
        return this;
    }

    // ======================== READING ========================
    @Nonnull
    public String name() {
        return this.name;
    }

    public int abilityId() {
        return this.abilityId;
    }

    /** {@link Tags#EMPTY} for a rule naming one ability. */
    @Nonnull
    public Tags tags() {
        return this.tags;
    }

    public boolean isTagged() {
        return !this.tags.isEmpty();
    }

    @Nonnull
    public WitnessKind kind() {
        return this.kind;
    }

    public int sources() {
        return this.sources;
    }

    public boolean accepts(@Nonnull WitnessSource source) {
        return (this.sources & source.bit()) != 0;
    }

    public int requiredTicks() {
        return this.requiredTicks;
    }

    public int requiredCount() {
        return this.requiredCount;
    }

    /** Progress that means done, in the unit {@link #kind()} counts. */
    public int target() {
        return this.kind == WitnessKind.STUDY ? this.requiredTicks : this.requiredCount;
    }

    public int graceTicks() {
        return this.graceTicks;
    }

    public boolean lapses() {
        return this.graceTicks >= 0;
    }

    public int repeatCooldownTicks() {
        return this.repeatCooldownTicks;
    }

    public int decayPerTick() {
        return this.decayPerTick;
    }

    @Nullable
    public ComponentType<EntityStore, ?> presenceType() {
        return this.presenceType;
    }

    @Nullable
    public String suppressedBy() {
        return this.suppressedBy;
    }

    /** Who the carried component came from: the owner function, else a mark's own owner, else null. */
    @Nullable
    public UUID ownerOf(@Nonnull Component<EntityStore> carried)
    {
        if (this.presenceOwner != null) return this.presenceOwner.apply(carried);
        return carried instanceof IMarker marker ? marker.markerUuid() : null;
    }

    public boolean perCaster() {
        return this.perCaster;
    }

    public boolean persistProgress() {
        return this.persistProgress;
    }

    public boolean clearOnDeath() {
        return this.clearOnDeath;
    }

    public boolean ignoresOwn() {
        return this.ignoreOwn;
    }

    /** Ticks a STUDY takes to fill on reflection alone, or 0 when it does not reflect. */
    public int passiveTicks() {
        return this.passiveTicks;
    }

    /** Progress units gained per tick from reflection: 0 unless a STUDY with {@link #passiveSeconds}. */
    public float passivePerTick()
    {
        if (this.kind != WitnessKind.STUDY || this.passiveTicks <= 0) return 0.0f;
        return (float) this.requiredTicks / this.passiveTicks;
    }

    /** Percent between progress reports, or 0 for none. */
    public int reportStep() {
        return this.reportStep;
    }

    /** Which report band {@code progress} sits in, or -1 when this rule does not report. */
    public int reportBand(int progress)
    {
        int target = target();
        if (this.reportStep <= 0 || target <= 0) return -1;
        return (int) ((long) progress * 100L / target) / this.reportStep;
    }

    @Nonnull
    public Witnessing.Completion completion() {
        return this.onComplete;
    }

    /** Seconds to whole ticks, at least one for any positive duration. */
    private static int ticks(float seconds)
    {
        if (seconds <= 0.0f) return 0;
        int converted = Math.round(seconds * TPS);
        return converted < 1 ? 1 : converted;
    }
}
