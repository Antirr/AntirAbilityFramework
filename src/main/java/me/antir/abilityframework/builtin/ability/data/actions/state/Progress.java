package me.antir.abilityframework.builtin.ability.data.actions.state;

import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.ActionList;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.data.asset.Bson;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import me.antir.abilityframework.builtin.ability.data.keys.DataKey;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.function.IntConsumer;

/**
 * Work that takes sustained effort, and slides back when you stop.
 *
 * <pre>
 * { "Progress": { "Key": "Cure:Poison", "PerSecond": 0.25, "DecayPerSecond": 0.05,
 *                 "OnProgress": [ { "Resources": { "Stat": { "Stat": "CursedEnergy", "Amount": 3 } } } ],
 *                 "OnComplete": [ { "Resources": { "Stat": { "Stat": "CursedEnergy", "Amount": 40 } } },
 *                                 { "RemoveEffect": "Poison" } ] } }
 * </pre>
 *
 * A keyed, entity-scoped meter accumulating toward 1, for effort that is not a phase (several can
 * advance at once while the program runs on). Resuming continues where it stopped.
 *
 * <ul>
 * <li>{@code DecayPerSecond}: idle decay, charged lazily from the last advance (no ticking system).</li>
 * <li>Each run executes exactly one hook: {@code OnProgress} to advance, or {@code OnComplete} on the
 *     step that would reach 1. A hook that stops holds the meter (no write, no stamp).</li>
 * <li>Sets {@code worked} while advancing, so a {@code Selector} keeps the option mid-cure.</li>
 * <li>A {@code Key} containing {@code $Each} is a template: one meter per loop member.</li>
 * </ul>
 */
public final class Progress implements IAction
{
    /** Suffix for the sibling key holding when this meter last advanced. */
    private static final String TOUCH_SUFFIX = "#t";

    private static final String EACH = "$Each";

    /**
     * Non-null for a {@code $Each} template, resolved per member at runtime. Works because
     * entity-scoped keys persist by name and are not gated by {@code DeclaredKeys}.
     */
    @Nullable
    private final String template;
    /** Resolved template keys by member id. */
    @Nullable
    private final Int2ObjectMap<DataKey[]> resolved;

    @Nullable
    private final DataKey key;
    @Nullable
    private final DataKey touch;
    private final Value perSecond;
    @Nullable
    private final Value decayPerSecond;
    private final ActionList onProgress;
    private final ActionList onComplete;

    public Progress(@Nullable String template, @Nullable DataKey key, @Nullable DataKey touch,
                    Value perSecond, @Nullable Value decayPerSecond,
                    ActionList onProgress, ActionList onComplete)
    {
        this.template = template;
        this.resolved = template == null ? null : new Int2ObjectOpenHashMap<>();
        this.key = key;
        this.touch = touch;
        this.perSecond = perSecond;
        this.decayPerSecond = decayPerSecond;
        this.onProgress = onProgress;
        this.onComplete = onComplete;
    }

    /** {@code { "Progress": { "Key": "Cure:Poison", "PerSecond": 0.25, "OnComplete": [ … ] } }}. */
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String name = Bson.str(config, "Key", "");
        if (name == null || name.isEmpty())
        {
            out.error("Key", "a progress meter needs a key to accumulate against");
            return;
        }
        if (!Bson.has(config, "PerSecond"))
        {
            out.error("PerSecond", "a progress meter needs a rate to advance at");
            return;
        }
        if (Bson.has(config, "Done"))
        {
            out.error("Done", "is now \"OnComplete\", and it runs before the meter resets — a cost in"
                + " it holds the meter instead of losing it");
            return;
        }

        boolean templated = name.contains(EACH);
        out.emit(new Progress(
            templated ? name : null,
            templated ? null : keyOf(name),
            templated ? null : touchKeyOf(name),
            out.value(Bson.get(config, "PerSecond"), "Progress.PerSecond", 0.0f),
            Bson.has(config, "DecayPerSecond")
                ? out.value(Bson.get(config, "DecayPerSecond"), "Progress.DecayPerSecond", 0.0f) : null,
            out.block(Bson.get(config, "OnProgress"), "OnProgress"),
            out.block(Bson.get(config, "OnComplete"), "OnComplete")));
    }

    /** Registered on demand; abilities naming the same key share one meter. */
    public static DataKey keyOf(String name) {
        return AbilityVocabulary.registerKey("Progress:" + name, DataKey.Scope.ENTITY, 0.0f, 0.0f, 1.0f);
    }

    /** Unclamped, unlike the meter: a 0..1 range would clamp the tick stamp. */
    private static DataKey touchKeyOf(String name) {
        return AbilityVocabulary.registerKey("Progress:" + name + TOUCH_SUFFIX, DataKey.Scope.ENTITY, 0.0f);
    }

    @Override
    public void declare(IntConsumer out)
    {
        this.onProgress.declare(out);
        this.onComplete.declare(out);
    }

    /**
     * {@code [key, touch]} for the bound member, cached per member. Null outside a loop rather than
     * minting a literal {@code "$Each"} key that would pool every member.
     */
    @Nullable
    private DataKey[] keysFor(AbilityContext ctx)
    {
        if (this.template == null) return null;

        int member = ctx.element();
        if (member == AbilityContext.NO_ELEMENT) return null;

        DataKey[] cached = this.resolved.get(member);
        if (cached != null) return cached;

        String name = this.template.replace(EACH, AbilityVocabulary.memberName(member));
        cached = new DataKey[] { keyOf(name), touchKeyOf(name) };
        this.resolved.put(member, cached);
        return cached;
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        DataKey key = this.key;
        DataKey touch = this.touch;
        if (this.template != null)
        {
            DataKey[] pair = keysFor(ctx);
            if (pair == null) return;
            key = pair[0];
            touch = pair[1];
        }
        execute(ctx, key, touch);
    }

    private void execute(AbilityContext ctx, DataKey key, DataKey touch)
    {
        float step = this.perSecond.get(ctx) * ctx.pulseSeconds();
        if (step <= 0.0f) return;

        float stored = decayed(ctx, key, touch);
        boolean landing = stored + step >= 1.0f;

        // Write only after a clean hook. A refused one writes nothing (not even the decayed value,
        // which would double-charge decay on the next read).
        if (!(landing ? this.onComplete : this.onProgress).run(ctx)) return;

        // A probe runs the hook it would run (costs check without spending) but writes nothing.
        if (!ctx.probing)
        {
            ctx.set(key, landing ? 0.0f : stored + step);
            ctx.set(touch, ctx.stamp());
        }
        ctx.worked = true;
    }

    private float decayed(AbilityContext ctx, DataKey key, DataKey touch)
    {
        float stored = ctx.get(key);
        if (stored <= 0.0f || this.decayPerSecond == null) return Math.max(0.0f, stored);

        float rate = this.decayPerSecond.get(ctx);
        if (rate <= 0.0f) return stored;

        int idleTicks = ctx.ticksSince(ctx.get(touch));
        if (idleTicks <= 0) return stored;

        return Math.max(0.0f, stored - rate * (idleTicks / (float) Math.max(1, ctx.tps())));
    }
}
