package me.antir.abilityframework.builtin.ability.data.actions.selection;

import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.ActionList;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.keys.DataKey;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Predicate;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

/**
 * Runs the first option(s) that have something to do: a prioritised fallback list, optionally
 * several deep.
 *
 * <pre>
 * { "Selector": {
 *     "Key": "RctTasks",
 *     "Concurrency": [ 1, 1, 1, 2, 2, 2, 2, 3, 3, 3 ],
 *     "Options": [
 *       { "Id": "Wounds", "Label": "Wounds", "EverySeconds": 0.5, "Do": [ …guard…, …work… ] },
 *       { "Id": "Brain",  "Label": "Brain",  "Unlock": "Level >= 7", "Do": [ …guard…, …work… ] } ] } }
 * </pre>
 *
 * For abilities aimed at a situation (mend the worst wound) rather than one effect.
 *
 * <ul>
 * <li>An option's guard prefix is its has-work test: an option that stops is skipped and the next
 *     tried. Guards must come first, since work before a failure is committed.</li>
 * <li>An option claims a slot only if it ran clean and set {@code worked}; an empty sweep does not
 *     claim.</li>
 * <li>Nothing to do leaves the cast running; {@code StopWhenIdle} ends it instead and makes the gate
 *     refuse.</li>
 * <li>Priority is declaration order. The player's choices are a positional disabled-bitmask on an
 *     entity key, so append new options rather than inserting.</li>
 * <li>A file-level {@code "Tasks": { "<Key>": [ … ] }} block appends options, so mods can patch them
 *     in ({@code "+RctTasks"}); inline lists are too deep for a document patch.</li>
 * <li>{@code Concurrency} (a value, can scale with level) runs several options. Latched options
 *     continue first, then free capacity is filled the same tick. The running set is a bitmask, so
 *     one option can never run twice at once.</li>
 * <li>Per option: {@code Id} (stable, keys saved prefs), {@code Label}, {@code Description},
 *     {@code Icon}, {@code EverySeconds} (own cadence), {@code Unlock} (live predicate),
 *     {@code Do}.</li>
 * </ul>
 */
public final class Selector implements IAction
{
    /** The mask lives in a float data slot, exact only up to 2^24. */
    public static final int MAX_OPTIONS = 24;

    /** So a radial can find the options it edits. */
    private static final Object2ObjectMap<String, Selector> BY_KEY = new Object2ObjectOpenHashMap<>();

    /**
     * Where this was authored ({@code moveName} is {@code ""} for {@code Execute}), so a wheel can
     * rebuild the right context to judge {@code Unlock} predicates in.
     */
    private final String abilityId;
    private final String moveName;
    /** The player's disabled-option mask. */
    private final DataKey disabled;
    /** Options mid-work, held across pulses so a task is finished rather than re-decided. */
    private final DataKey latch;
    private final Option[] options;
    @Nullable
    private final Value concurrency;
    private final boolean stopWhenIdle;

    public Selector(String abilityId, String moveName, DataKey disabled, DataKey latch,
                    Option[] options, @Nullable Value concurrency, boolean stopWhenIdle)
    {
        this.abilityId = abilityId;
        this.moveName = moveName;
        this.disabled = disabled;
        this.latch = latch;
        this.options = options;
        this.concurrency = concurrency;
        this.stopWhenIdle = stopWhenIdle;
    }

    // ======================== AUTHORING ========================
    /** {@code { "Selector": { "Key": "RctTasks", "Options": [ … ] } }}. */
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String key = Bson.str(config, "Key", "");
        if (key == null || key.isEmpty())
        {
            out.error("Key", "a selector needs a key — it is where the player's choices are stored");
            return;
        }

        // Inline first, then the file-level Tasks block. See AbilityCompile#task.
        List<BsonValue> authored = new ArrayList<>(Bson.list(config, "Options"));
        authored.addAll(Bson.asList(out.task(key)));
        if (authored.isEmpty())
        {
            out.error("Options", "a selector with no options can never do anything — declare them"
                + " inline, or under a file-level \"Tasks\" block named \"" + key + "\"");
            return;
        }
        if (authored.size() > MAX_OPTIONS)
        {
            out.error("Options", "a selector holds at most " + MAX_OPTIONS + " options; this has "
                + authored.size());
            return;
        }

        Option[] options = new Option[authored.size()];
        for (int i = 0; i < authored.size(); i++)
        {
            Option option = Option.compile(key, authored.get(i), out);
            if (option == null) return;
            options[i] = option;
        }

        Selector selector = new Selector(out.abilityId(), out.moveName(),
            keyOf(key), keyOf(key + "#held"), options,
            Bson.has(config, "Concurrency")
                ? out.value(Bson.get(config, "Concurrency"), "Selector.Concurrency", 1.0f) : null,
            Bson.bool(config, "StopWhenIdle", false));

        // Last compile wins, so a hot reload updates the wheel.
        synchronized (BY_KEY)
        {
            BY_KEY.put(key, selector);
        }
        out.emit(selector);
    }

    private static DataKey keyOf(String name) {
        return AbilityVocabulary.registerKey("Selector:" + name, DataKey.Scope.ENTITY, 0.0f);
    }

    @Nullable
    public static Selector byKey(@Nullable String key)
    {
        if (key == null) return null;
        synchronized (BY_KEY)
        {
            return BY_KEY.get(key);
        }
    }

    public String abilityId() {
        return this.abilityId;
    }

    public String moveName() {
        return this.moveName;
    }

    public DataKey disabledKey() {
        return this.disabled;
    }

    /** In declaration order. */
    public Option[] options() {
        return this.options;
    }

    public static boolean isEnabled(int disabledMask, int index) {
        return (disabledMask & (1 << index)) == 0;
    }

    public static int toggled(int disabledMask, int index) {
        return disabledMask ^ (1 << index);
    }

    @Override
    public void declare(IntConsumer out)
    {
        for (Option option : this.options)
            option.body.declare(out);
    }

    // ======================== EXECUTION ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        if (this.options.length == 0) return;
        if (ctx.probing)
        {
            probe(ctx);
            return;
        }

        boolean outerWorked = ctx.worked;
        int disabled = (int) ctx.get(this.disabled);
        int held = (int) ctx.get(this.latch);
        int capacity = capacity(ctx);

        int running = 0;
        int attempted = 0;
        int claimed = 0;

        // Continue latched options first, so the selector does not oscillate and decay progress.
        for (int i = 0; i < this.options.length; i++)
        {
            int bit = 1 << i;
            if ((held & bit) == 0) continue;
            // Switched off or re-locked: drop the latch.
            if (!eligible(ctx, i, disabled)) continue;
            // Off-beat or over capacity keeps the latch, so a slow task is not elbowed out.
            if (!due(ctx, i) || claimed >= capacity)
            {
                running |= bit;
                continue;
            }
            attempted |= bit;
            if (!run(ctx, i)) continue;
            running |= bit;
            claimed++;
        }

        // Then fill free capacity this same pulse.
        for (int i = 0; i < this.options.length && claimed < capacity; i++)
        {
            int bit = 1 << i;
            if ((running & bit) != 0 || (attempted & bit) != 0) continue;
            if (!eligible(ctx, i, disabled) || !due(ctx, i)) continue;

            attempted |= bit;
            if (!run(ctx, i)) continue;
            running |= bit;
            claimed++;
        }

        if (running != held) ctx.set(this.latch, running);

        ctx.worked = outerWorked || claimed > 0;
        if (claimed == 0 && this.stopWhenIdle) idle(ctx);
    }

    /**
     * For the gate: runs option bodies with {@code probing} set, leaving no stamp or latch and
     * rolling back each refusal. Ignores cadence, or a button would flicker with the slowest option.
     */
    private void probe(AbilityContext ctx)
    {
        boolean outerWorked = ctx.worked;
        int disabled = (int) ctx.get(this.disabled);

        for (int i = 0; i < this.options.length; i++)
        {
            if (!eligible(ctx, i, disabled)) continue;

            ctx.worked = false;
            float outerPulse = ctx.setPulseSeconds(elapsedSeconds(ctx, i));
            boolean completed = this.options[i].body.run(ctx);
            ctx.setPulseSeconds(outerPulse);

            boolean claimed = completed && ctx.worked;
            standDown(ctx);
            if (claimed)
            {
                ctx.worked = true;
                return;
            }
        }

        ctx.worked = outerWorked;
        if (this.stopWhenIdle) idle(ctx);
    }

    private void idle(AbilityContext ctx)
    {
        if (ctx.blocked == null) ctx.blocked = "nothing to do";
        ctx.stop(AbilityContext.END_REFUSED);
    }

    /**
     * Clears what a refused option left on the context, including {@code endReason} (stop records
     * only the first answer, which would otherwise leak into the real ending).
     */
    static void standDown(AbilityContext ctx)
    {
        ctx.flow = AbilityContext.RUN;
        ctx.endReason = AbilityContext.END_COMPLETE;
        ctx.blocked = null;
    }

    private int capacity(AbilityContext ctx)
    {
        if (this.concurrency == null) return 1;
        return Math.max(1, Math.min(this.options.length, Math.round(this.concurrency.get(ctx))));
    }

    private boolean eligible(AbilityContext ctx, int index, int disabled)
    {
        return (disabled & (1 << index)) == 0 && this.options[index].unlock.test(ctx);
    }

    /**
     * Runs one option; true when it claimed the pulse. Credited with the time since that option last
     * ran, so per-second rates hold at any cadence.
     */
    private boolean run(AbilityContext ctx, int index)
    {
        Option option = this.options[index];

        ctx.worked = false;

        float outerPulse = ctx.setPulseSeconds(elapsedSeconds(ctx, index));
        ctx.set(option.lastRun, ctx.stamp());
        boolean completed = option.body.run(ctx);
        ctx.setPulseSeconds(outerPulse);

        if (completed && ctx.worked) return true;

        if (!completed) standDown(ctx);
        return false;
    }

    // ======================== PER-OPTION CADENCE ========================
    /** Whether an option's own cadence is due. Read-only; {@link #run} takes the stamp. */
    private boolean due(AbilityContext ctx, int index)
    {
        Option option = this.options[index];
        if (option.everySeconds == null) return true;

        float cadence = option.everySeconds.get(ctx);
        if (cadence <= 0.0f) return true;

        int elapsed = ctx.ticksSince(ctx.get(option.lastRun));
        if (elapsed < 0) return true; // never run
        return elapsed / (float) Math.max(1, ctx.tps()) >= cadence;
    }

    /**
     * Seconds to credit: elapsed since the option last ran, clamped to one period plus a pulse. The
     * stamp persists across channels, so without the clamp an idle hour would be paid out at once;
     * the pulse of slack keeps a run delayed by contention lossless.
     */
    private float elapsedSeconds(AbilityContext ctx, int index)
    {
        Option option = this.options[index];
        float pulse = ctx.pulseSeconds();

        float cadence = option.everySeconds != null ? option.everySeconds.get(ctx) : 0.0f;
        float period = cadence > 0.0f ? cadence : pulse;

        int elapsedTicks = ctx.ticksSince(ctx.get(option.lastRun));
        // Never run: one period, so a slow task's opening step matches every step after it.
        if (elapsedTicks < 0) return period;

        float elapsed = elapsedTicks / (float) Math.max(1, ctx.tps());
        return Math.min(Math.max(elapsed, pulse), period + pulse);
    }

    // ======================== OPTIONS ========================
    public static final class Option
    {
        private final String id;
        private final String label;
        private final String description;
        private final String icon;
        private final ActionList body;
        @Nullable
        private final Value everySeconds;
        /** Evaluated live; a locked option never runs and is hidden from the wheel. */
        private final Predicate unlock;
        private final DataKey lastRun;

        Option(String id, String label, String description, String icon, ActionList body,
               @Nullable Value everySeconds, Predicate unlock, DataKey lastRun)
        {
            this.id = id;
            this.label = label;
            this.description = description;
            this.icon = icon;
            this.body = body;
            this.everySeconds = everySeconds;
            this.unlock = unlock;
            this.lastRun = lastRun;
        }

        @Nullable
        static Option compile(String selectorKey, BsonValue authored, AbilityCompile out)
        {
            BsonDocument config = Bson.asDoc(authored);
            String id = Bson.str(config, "Id", "");
            if (id == null || id.isEmpty())
            {
                out.error("Id", "a selector option needs a stable id — the wheel and the saved"
                    + " preferences are both keyed by it");
                return null;
            }

            out.push("Options[" + id + "]");
            try
            {
                String label = Bson.str(config, "Label", "");
                return new Option(id,
                    label == null || label.isEmpty() ? id : label,
                    Bson.str(config, "Description", ""),
                    Bson.str(config, "Icon", ""),
                    out.block(Bson.get(config, "Do"), "Do"),
                    Bson.has(config, "EverySeconds")
                        ? out.value(Bson.get(config, "EverySeconds"), "EverySeconds", 0.0f) : null,
                    out.predicate(Bson.get(config, "Unlock"), "Unlock"),
                    keyOf(selectorKey + "#ran:" + id));
            }
            finally
            {
                out.pop();
            }
        }

        public String id() {
            return this.id;
        }

        public String label() {
            return this.label;
        }

        public String description() {
            return this.description;
        }

        public String icon() {
            return this.icon;
        }

        /** The same live predicate {@link #eligible} asks, for a wheel to hide locked options. */
        public boolean isUnlocked(AbilityContext ctx) {
            return this.unlock.test(ctx);
        }
    }
}
