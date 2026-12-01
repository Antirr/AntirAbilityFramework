package me.antir.abilityframework.builtin.ability3.core.action.control;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.program.ProgramBuilder;
import me.antir.abilityframework.builtin.ability3.core.registry.AbilityRegistries;
import me.antir.abilityframework.builtin.ability3.core.unlock.UnlockContext;
import me.antir.abilityframework.builtin.ability3.core.unlock.UnlockRequirement;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.CastResult;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.debug.CastTrace;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Runs the first option(s) that have something to do — a prioritised fallback list, optionally
 * several deep.
 *
 * <p>Written for abilities that are pointed at a situation rather than at a single effect. Reverse
 * Technique is the case: it should mend the worst thing wrong with the caster, and "which
 * thing is worst" is a search over live state. Expressed as nested {@code If}s that search reads as a
 * branch chain that can only ask "which mode did the player pick", never "which mode has work" — so a
 * healthy sorcerer channelling at a severed arm would sit there healing nothing.
 *
 * <p>An option's own guard prefix IS its has-work test. Each {@code Execute} runs as a probe: if any
 * action in it fails, the option is skipped and the next is tried; the first that runs clean wins the
 * tick and nothing after it runs. So authors put cheap side-effect-free guards first and the real
 * work after — the same contract moves already follow. An option that fails HALFWAY has already
 * committed whatever ran before the failure, which is why that ordering is a rule and not a style.
 *
 * <p>Priority is declaration order and is not the player's to rearrange. What they choose is which
 * options are ELIGIBLE, stored as a disabled-bitmask under {@code Key} on the caster's
 * {@link AbilityData} — no component and no schema of its own, and persisted because AbilityData is.
 * A cleared bit is the default, so an untouched caster has everything switched on.
 *
 * <p>Finding nothing to do is not a failure: the selector leaves the cast's result alone so a channel
 * holding over a fully-mended caster keeps running rather than collapsing.
 *
 * <p><b>Concurrency.</b> {@code Concurrency} lets several options run at once, and because it is a
 * {@code ScaledFloat} that capacity can grow with level — a novice mends one thing at a time, a
 * master several. Options already in hand are continued before any new one is picked up, and a worker
 * whose option finishes takes the next thing down the ladder in the SAME tick rather than idling. The
 * running set is a bitmask, so one option can never be worked twice at once; see {@link #execute} for
 * why that matters more than it looks.
 *
 * <pre>{ "Type": "Selector", "Key": "RctTasks", "Options": [
 *   { "Id": "Limbs", "Label": "Limbs", "Execute": [ ...guard..., ...work... ] },
 *   { "Id": "Health", "Label": "Health", "Execute": [ ...guard..., ...work... ] } ] }</pre>
 */
public class SelectorAction implements Action
{
    private static final Option[] NO_OPTIONS = new Option[0];

    public static final BuilderCodec<SelectorAction> CODEC = BuilderCodec.builder(SelectorAction.class, SelectorAction::new)
        .append(new KeyedCodec<>("Key", Codec.STRING, true), (a, v) -> a.key = v, a -> a.key)
        .documentation("Where the player's disabled-option mask lives on the caster, and what a radial targets " + "to edit it. Distinct keys are independent selectors.").add()
        .append(new KeyedCodec<>("Options", new ArrayCodec<>(Option.CODEC, Option[]::new)), (a, v) -> a.options = v != null ? v : NO_OPTIONS, a -> a.options)
        .documentation("Tried in DECLARATION order; the first whose Execute runs without failing wins.").add()
        .append(new KeyedCodec<>("Concurrency", ScaledFloat.CODEC), (a, v) -> a.concurrency = v, a -> a.concurrency)
        .documentation("How many options may run at once (default 1); scales per level, e.g. \"1 + floor(level / 4)\". "
                + "Each running option is a DISTINCT one — the same option is never worked twice in parallel.").add()
        .build();

    /** Beyond this an option's index no longer fits the bitmask a selector can store. */
    public static final int MAX_OPTIONS = 31;

    /** Suffix for the sibling key holding the BITMASK of options currently mid-work. */
    private static final String LATCH_SUFFIX = "#sel";

    /** Prefix for the per-option sibling key holding the world tick that option last ran on. */
    private static final String RAN_SUFFIX = "#ran:";

    /** Every linked selector by key, so a radial can find the options it edits. */
    private static final Map<String, SelectorAction> BY_KEY = new ConcurrentHashMap<>();

    private String key = "";
    private Option[] options = NO_OPTIONS;
    private ScaledFloat concurrency;
    private int dataKey = Integer.MIN_VALUE;
    private int latchKey = Integer.MIN_VALUE;
    /** Per-option "last ran on this tick" keys, in option order; sized at link. */
    private int[] lastRunKeys = new int[0];

    /** The selector registered under {@code key}, or {@code null} — how {@code OpenSelectorRadial} resolves. */
    public static SelectorAction byKey(String key) {
        return key != null ? BY_KEY.get(key) : null;
    }

    /** Where the player's disabled-option mask lives, for a radial editing the same selector. */
    public int dataKey() {
        return dataKey;
    }

    /** The options in declaration order — what a radial reads to build its slices. */
    public Option[] options() {
        return options;
    }

    public String key() {
        return key;
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (key == null || key.isBlank())
        {
            ctx.error("Selector needs a \"Key\"");
            return;
        }
        if (options.length == 0) ctx.error("Selector has no \"Options\"");
        if (options.length > MAX_OPTIONS)
            ctx.error("Selector has " + options.length + " options; the eligibility mask holds " + MAX_OPTIONS);

        dataKey = DataKeys.intern(key);
        latchKey = DataKeys.intern(key + LATCH_SUFFIX);
        if (concurrency != null) concurrency.resolve(ctx, "Concurrency");
        lastRunKeys = new int[options.length];
        for (int i = 0; i < options.length; i++)
        {
            Option option = options[i];
            if (option.id == null || option.id.isBlank()) ctx.error("Selector option needs an \"Id\"");
            option.execute.link(ctx, "Options[" + option.id + "]");
            for (UnlockRequirement requirement : option.unlock) requirement.link(ctx);
            if (option.everySeconds != null) option.everySeconds.resolve(ctx, "Options[" + option.id + "].EverySeconds");
            lastRunKeys[i] = DataKeys.intern(key + RAN_SUFFIX + option.id);
        }
        BY_KEY.put(key, this);
    }

    /**
     * Options are CONTROL FLOW: their programs are separate blocks, not part of the enclosing list,
     * so they have to be compiled here or every option runs as a zero-length range — silently, since
     * an empty run leaves {@code ctx.result} at OK and the option therefore reports that it CLAIMED
     * the tick. A selector missing this looks exactly like one whose every option is doing its job.
     */
    @Override
    public void compileChildren(ProgramBuilder builder)
    {
        for (Option option : options) option.execute.compile(builder);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.caster == null || !ctx.caster.isValid() || options.length == 0) return;

        int disabled = dataKey != Integer.MIN_VALUE ? (int) AbilityData.read(ctx.commandBuffer, ctx.caster, dataKey, 0.0) : 0;
        int held = heldMask(ctx);
        int capacity = capacity(ctx);
        CastResult saved = ctx.result;

        // The running set is a BITMASK, not a list of slots, and that is the whole defence against
        // working one option twice at once. Two parallel workers on the same option would drive the
        // same Progress key from both, so the first to complete would remove what the second is still
        // accumulating against — a meter counting up toward something that no longer exists. A set
        // cannot hold a duplicate, so the situation is unrepresentable rather than merely avoided.
        int running = 0;
        int attempted = 0;
        int waiting = 0;
        int worked = 0;

        // CONTINUE what is already in hand before looking at anything new. Re-searching from scratch
        // every tick would let the selector oscillate between two options that alternate having work,
        // abandoning (and so decaying) the Progress of whichever it dropped.
        for (int i = 0; i < options.length; i++)
        {
            int bit = 1 << i;
            if ((held & bit) == 0) continue;
            if (!eligible(ctx, i, disabled)) continue; // switched off / re-locked mid-work: drop the latch
            // Off-beat or over capacity, the option KEEPS its latch: it is still the thing being
            // worked on, just not this pulse. Losing it here would hand its slot to the option below
            // on every gap and let a slow task be permanently elbowed out by a fast one.
            if (!due(ctx, i)) { running |= bit; waiting |= bit; continue; }
            if (worked >= capacity) { running |= bit; continue; }
            attempted |= bit;
            if (!run(ctx, i)) continue;
            running |= bit;
            worked++;
        }

        // Then fill whatever capacity is free — a worker that just finished picks up the next thing
        // down the ladder in the same tick rather than idling until the next one.
        for (int i = 0; i < options.length && worked < capacity; i++)
        {
            int bit = 1 << i;
            if ((running & bit) != 0 || (attempted & bit) != 0 || !eligible(ctx, i, disabled)) continue;
            if (!due(ctx, i)) { waiting |= bit; continue; }
            attempted |= bit;
            if (!run(ctx, i)) continue;
            running |= bit;
            worked++;
        }

        setHeldMask(ctx, running);

        // A selector that finds no work is INDISTINGUISHABLE in play from one that never ran — the
        // channel keeps going, the upkeep keeps draining, and nothing says why. That is exactly the
        // case worth narrating, so the trace covers the stand-down as well as the claim.
        if (CastTrace.active()) trace(ctx, disabled, capacity, running, attempted, waiting);

        // Nothing was eligible or nothing had work — neither is a failure of the selector itself.
        if (worked == 0) ctx.result = saved;
    }

    /** One line per pulse: capacity, then every option as worked / waiting / off / locked / no-work / capped. */
    private void trace(AbilityContext ctx, int disabled, int capacity, int running, int attempted, int waiting)
    {
        StringBuilder sb = new StringBuilder("selector ").append(key)
            .append(" cap=").append(capacity).append(' ');
        for (int i = 0; i < options.length; i++)
        {
            int bit = 1 << i;
            if (i > 0) sb.append(", ");
            sb.append(options[i].id).append('=');
            // Waiting is checked FIRST: an off-beat option keeps its latch, so it is in `running`
            // without having done anything this pulse — reporting that as WORKED is the same lie
            // the uncompiled-options bug told.
            if ((waiting & bit) != 0) sb.append("waiting");
            else if ((running & bit) != 0 && (attempted & bit) != 0) sb.append("WORKED");
            else if ((running & bit) != 0) sb.append("held");
            else if ((disabled & bit) != 0) sb.append("off");
            else if (!options[i].isUnlocked(ctx.store, ctx.commandBuffer, ctx.caster,
                    ctx.program != null ? ctx.program.id : "", ctx.level)) sb.append("locked");
            else if ((attempted & bit) != 0) sb.append("no-work");
            else sb.append("capped"); // capacity ran out before this one was reached
        }
        CastTrace.log(ctx.commandBuffer, ctx.caster, sb.toString());
    }

    /** How many options may run at once this tick, at least one. */
    private int capacity(AbilityContext ctx)
    {
        if (concurrency == null) return 1;
        return Math.max(1, Math.min(options.length, Math.round(ctx.scaled(concurrency))));
    }

    /**
     * Runs one option as a probe; {@code true} when it claimed the tick.
     *
     * <p>The run is credited with the time SINCE THAT OPTION LAST RAN, not with the channel's pulse
     * length — an option on a half-second cadence inside a tenth-second channel stands for the whole
     * half second. Bounded: see {@link #elapsedSeconds} for why an unclamped reading of that gap is
     * a loaded gun rather than a nicety.
     */
    private boolean run(AbilityContext ctx, int index)
    {
        ctx.result = CastResult.OK;
        double credit = elapsedSeconds(ctx, index);
        stampRun(ctx, index);
        ctx.withPulseSeconds(credit, () -> options[index].execute.run(ctx));
        return ctx.result == CastResult.OK;
    }

    // ======================== PER-OPTION CADENCE ========================
    /**
     * Whether option {@code index} is due to run this pulse.
     *
     * <p>Lets one channel drive tasks that want different rhythms: cooldown reduction wants to be
     * fine-grained so the bar slides rather than jumps, while mending a limb ten times a second is
     * pure overhead. Without this the channel's interval is a single compromise serving neither —
     * the whole reason the pulse rate ended up load-bearing in the first place.
     *
     * <p>Read-only: the stamp is written by {@link #run}, so probing costs nothing and an option
     * that turns out to have no work does not consume its slot in the cadence.
     */
    private boolean due(AbilityContext ctx, int index)
    {
        ScaledFloat every = options[index].everySeconds;
        if (every == null || index >= lastRunKeys.length) return true; // every pulse
        float cadence = ctx.scaled(every);
        if (cadence <= 0f) return true;

        long last = lastRun(ctx, index);
        // Never run, or a stamp ahead of now (the tick counter went backwards under a persisted
        // stamp) — run rather than wait out a cadence that could never elapse.
        if (last <= 0L || last > ctx.tick()) return true;
        return (ctx.tick() - last) / (double) Math.max(1, ctx.tps()) >= cadence;
    }

    /**
     * Seconds of work this run should be credited with — elapsed since the option last ran, CLAMPED
     * to one period plus a pulse of slack.
     *
     * <p>The clamp is the whole safety of the scheme. The stamp lives on {@link AbilityData}, which
     * PERSISTS: stop channelling, walk away, come back an hour later, and a raw elapsed reading
     * hands the first pulse an hour of credit. Every rate-based action downstream then fires once
     * for that whole hour — a cooldown reduction that erases any timer outright, a heal that fills
     * the bar, a burnout accrual that lands a fistful of stacks for a single pulse. The gap between
     * two channels is time nobody was channelling and must not be payable.
     *
     * <p>One period of slack is deliberate rather than a flat "credit the period": within a channel
     * a run can legitimately be a pulse or two late — the option lost its slot to a higher-priority
     * one at capacity, or the pulse itself drifted — and paying for that keeps contention lossless
     * instead of quietly taxing whichever task sits lower on the ladder.
     */
    private double elapsedSeconds(AbilityContext ctx, int index)
    {
        double pulse = ctx.pulseSeconds();
        if (index >= lastRunKeys.length) return pulse;

        ScaledFloat every = options[index].everySeconds;
        float cadence = every != null ? ctx.scaled(every) : 0f;
        double period = cadence > 0f ? cadence : pulse;

        long last = lastRun(ctx, index);
        // Never run, or a stamp from the future (a world whose tick counter went backwards): one
        // period, so a slow task's opening step matches every step after it.
        if (last <= 0L || last > ctx.tick()) return period;

        double elapsed = (ctx.tick() - last) / (double) Math.max(1, ctx.tps());
        return Math.min(Math.max(elapsed, pulse), period + pulse);
    }

    private long lastRun(AbilityContext ctx, int index) {
        return (long) AbilityData.read(ctx.commandBuffer, ctx.caster, lastRunKeys[index], 0.0);
    }

    private void stampRun(AbilityContext ctx, int index)
    {
        if (index >= lastRunKeys.length) return;
        AbilityData data = ctx.ensureComponent(ctx.caster, AbilityData.getComponentType());
        if (data != null) data.setNumber(lastRunKeys[index], ctx.tick());
    }

    /** Switched on by the player, and unlocked for them. */
    private boolean eligible(AbilityContext ctx, int index, int disabled)
    {
        if ((disabled & (1 << index)) != 0) return false;
        return options[index].isUnlocked(ctx.store, ctx.commandBuffer, ctx.caster, ctx.program != null ? ctx.program.id : "", ctx.level);
    }

    // ======================== HELD SET ========================
    /** Bitmask of options currently mid-work. */
    private int heldMask(AbilityContext ctx)
    {
        if (latchKey == Integer.MIN_VALUE) return 0;
        return (int) AbilityData.read(ctx.commandBuffer, ctx.caster, latchKey, 0.0);
    }

    private void setHeldMask(AbilityContext ctx, int mask)
    {
        if (latchKey == Integer.MIN_VALUE) return;
        AbilityData data = ctx.ensureComponent(ctx.caster, AbilityData.getComponentType());
        if (data != null) data.setNumber(latchKey, mask);
    }

    /** Whether option {@code index} is currently switched on for this caster. */
    public static boolean isEnabled(int disabledMask, int index) {
        return (disabledMask & (1 << index)) == 0;
    }

    /** The mask with option {@code index} flipped. */
    public static int toggled(int disabledMask, int index) {
        return disabledMask ^ (1 << index);
    }

    /** One branch of a selector: a name for the wheel, and the work it stands for. */
    public static class Option
    {
        public static final BuilderCodec<Option> CODEC = BuilderCodec.builder(Option.class, Option::new)
            .append(new KeyedCodec<>("Id", Codec.STRING, true), (o, v) -> o.id = v, o -> o.id)
            .documentation("Stable identifier. Position in the list is what the eligibility mask stores, so "
                    + "REORDERING options shuffles saved preferences; append rather than insert.").add()
            .append(new KeyedCodec<>("Label", Codec.STRING), (o, v) -> o.label = v != null ? v : "", o -> o.label)
            .documentation("Caption on the radial; falls back to Id.").add()
            .append(new KeyedCodec<>("Description", Codec.STRING), (o, v) -> o.description = v != null ? v : "", o -> o.description)
            .documentation("Tooltip on the radial.").add()
            .append(new KeyedCodec<>("Icon", Codec.STRING), (o, v) -> o.icon = v != null ? v : "", o -> o.icon)
            .documentation("Optional radial icon path.").add()
            .append(new KeyedCodec<>("Execute", ActionList.CODEC), (o, v) -> o.execute = v != null ? v : ActionList.EMPTY, o -> o.execute)
            .documentation("Guards first, work after: a failure anywhere skips to the next option, but whatever "
                    + "already ran is not undone.").add()
            .append(new KeyedCodec<>("EverySeconds", ScaledFloat.CODEC), (o, v) -> o.everySeconds = v, o -> o.everySeconds)
            .documentation("This option's OWN cadence, so one channel can drive tasks with different rhythms: set "
                    + "the channel's IntervalSeconds to the FINEST rate any option wants and let the coarser ones "
                    + "declare theirs here. Absent = every pulse. A run is credited with the time actually elapsed "
                    + "since the option last ran, so per-second rates inside it stay honest whatever the cadence; "
                    + "per-run costs are NOT rescaled and should be authored against it.").add()
            .append(new KeyedCodec<>("Unlock", new ArrayCodec<>(AbilityRegistries.UNLOCK_REQUIREMENTS, UnlockRequirement[]::new)),
                    (o, v) -> o.unlock = v != null ? v : UnlockRequirement.EMPTY, o -> o.unlock)
            .documentation("Gates on the caster learning this option at all — same requirement types a move or state "
                    + "uses. A locked option is never run and never appears on the wheel, so it cannot be switched on "
                    + "by accident before it is earned.").add()
            .build();

        private String id = "";
        private String label = "";
        private String description = "";
        private String icon = "";
        private ActionList execute = ActionList.EMPTY;
        private ScaledFloat everySeconds;
        private UnlockRequirement[] unlock = UnlockRequirement.EMPTY;

        /**
         * Whether the caster has earned this option. Evaluated live rather than cached on the book the
         * way state unlocks are: there are only a handful of options, and a fresh check means an
         * option that unlocks mid-channel (or while the wheel is open) lights up immediately instead
         * of waiting for a reevaluate sweep.
         */
        public boolean isUnlocked(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                                  Ref<EntityStore> entity, String abilityId, int level)
        {
            if (unlock.length == 0) return true;

            UnlockContext ctx = new UnlockContext();
            ctx.begin(store, commandBuffer, entity, abilityId, level);
            for (UnlockRequirement requirement : unlock) if (!requirement.isMet(ctx)) return false;
            return true;
        }

        public String id() {
            return id;
        }

        public String label() {
            return label.isEmpty() ? id : label;
        }

        public String description() {
            return description;
        }

        public String icon() {
            return icon;
        }
    }
}
