package me.antir.abilityframework.builtin.ability3.core.action.control;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.program.ProgramBuilder;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Work that takes sustained effort rather than one tick — and that slides back when you stop.
 *
 * <p>Some things should not happen the instant an ability touches them. Burning a poison out, or
 * regrowing an arm, is minutes of concentration in fiction and ought to be seconds of held channel in
 * play. An action that simply fires on a tick cannot express that; this accumulates toward 1.0 and
 * only then runs {@code OnComplete}.
 *
 * <p>{@code DecayPerSecond} is what stops progress being a ratchet. Without it a caster could chip a
 * cure one tick at a time across a whole fight and finish it whenever they liked, which makes a long
 * cure no harder than a short one — just more patient. With it, walking away costs you: come back to
 * a half-cured poison after ten seconds and there is materially more than half left to do. Decay is
 * charged lazily from the last time this key advanced, so it applies across channel drops, ability
 * switches and relogs without needing a ticking system of its own.
 *
 * <p>Progress is keyed, so several of these coexist independently — one per affliction being cured,
 * one per limb being regrown — and resuming picks up where it left off rather than restarting.
 *
 * <p><b>Succeeds while it is advancing.</b> It only fails if it cannot store progress at all. That
 * matters under {@link SelectorAction}: a cure in progress must keep winning its slot, or the
 * selector would fall through to something else mid-cure. What ends the option is its own guard —
 * the affliction is gone — not this action reporting completion.
 *
 * <pre>{ "Type": "Progress", "Key": "Cure:Poison", "PerTick": 0.125, "DecayPerSecond": 0.05,
 *   "OnComplete": [ { "Type": "RemoveEffect", "Effect": "Poison", "Target": "Caster" } ] }</pre>
 */
public class ProgressAction implements Action
{
    /** Suffix for the sibling key holding the world tick this progress last advanced on. */
    private static final String TOUCH_SUFFIX = "#t";

    public static final BuilderCodec<ProgressAction> CODEC = BuilderCodec.builder(ProgressAction.class, ProgressAction::new)
        .append(new KeyedCodec<>("Key", Codec.STRING, true), (a, v) -> a.key = v, a -> a.key)
        .documentation("Identifies this progress meter on the caster. Distinct keys advance independently, so "
                + "\"Cure:Poison\" and \"Cure:Burn\" do not share a bar.").add()
        .append(new KeyedCodec<>("PerTick", ScaledFloat.CODEC), (a, v) -> a.perTick = v, a -> a.perTick)
        .documentation("Fraction of the whole added each time this runs. 0.125 on a 0.5s channel interval = 4 seconds "
                + "of held channel; scales per level like any ScaledFloat.").add()
        .append(new KeyedCodec<>("DecayPerSecond", ScaledFloat.CODEC), (a, v) -> a.decayPerSecond = v, a -> a.decayPerSecond)
        .documentation("Fraction drained per second since this key last advanced (default 0 = a ratchet that never "
                + "slides back). Charged lazily on the next advance, so it costs nothing while idle.").add()
        .append(new KeyedCodec<>("OnComplete", ActionList.CODEC), (a, v) -> a.onComplete = v, a -> a.onComplete)
        .documentation("Runs once when progress reaches 1.0; the meter resets to 0 in the same tick.").add()
        .build();

    private String key = "";
    private ScaledFloat perTick;
    private ScaledFloat decayPerSecond;
    private ActionList onComplete = ActionList.EMPTY;

    /** Interned once at link time — the key is fixed by the author, so re-interning per tick is waste. */
    private int dataKey = Integer.MIN_VALUE;
    private int touchKey = Integer.MIN_VALUE;

    @Override
    public void link(LinkContext ctx)
    {
        if (key == null || key.isBlank())
        {
            ctx.error("Progress needs a \"Key\"");
            return;
        }
        if (perTick == null) ctx.error("Progress needs a \"PerTick\"");
        else perTick.resolve(ctx, "PerTick");
        if (decayPerSecond != null) decayPerSecond.resolve(ctx, "DecayPerSecond");

        dataKey = DataKeys.intern(key);
        touchKey = DataKeys.intern(key + TOUCH_SUFFIX);
        onComplete.link(ctx, "OnComplete");
    }

    /** OnComplete is a separate block; without this it compiles to nothing and never fires. */
    @Override
    public void compileChildren(ProgramBuilder builder)
    {
        onComplete.compile(builder);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.caster == null || !ctx.caster.isValid() || dataKey == Integer.MIN_VALUE) return;

        float step = ctx.scaled(perTick);
        if (step <= 0f) return;

        AbilityData data = ctx.ensureComponent(ctx.caster, AbilityData.getComponentType());
        if (data == null) return;

        long now = ctx.store.getExternalData().getWorld().getTick();
        float decayRate = decayPerSecond != null ? Math.max(0f, ctx.scaled(decayPerSecond)) : 0f;
        double value = decayed(data, now, ctx.store.getExternalData().getWorld().getTps(), decayRate) + step;
        data.setNumber(touchKey, now);

        if (value < 1.0)
        {
            data.setNumber(dataKey, value);
            return;
        }

        // Reset BEFORE running OnComplete: the payload may remove what this was curing, and a
        // completed meter left at 1.0 would re-fire the moment anything touched the key again.
        data.setNumber(dataKey, 0.0);
        data.setNumber(touchKey, now);
        onComplete.run(ctx);
    }

    /**
     * Advances a progress meter that another action owns — for work whose key is only known at
     * runtime (curing whichever affliction the caster happens to be carrying, regrowing whichever
     * limb is worst), where the authored {@code Key} of a {@link ProgressAction} cannot name it.
     *
     * <p>Same storage, same lazy decay, so a runtime-keyed meter behaves identically to an authored
     * one and the two can be reasoned about together.
     *
     * @return true when this advance completed the meter (and reset it to 0)
     */
    /**
     * The stored progress on {@code key} with idle decay charged against it, WITHOUT committing
     * anything — what {@link #advance} would start from.
     *
     * <p>Exists so a caller can know whether the next advance would COMPLETE before it commits to
     * it: work that costs more to finish than to continue has to test affordability against the
     * right price, and it cannot learn which price applies from a call that has already spent the
     * progress. Reading is free of side effects, so a probe that then declines to advance leaves the
     * meter exactly where it was.
     */
    public static double progress(AbilityContext ctx, String key, float decayPerSecond)
    {
        if (ctx.caster == null || !ctx.caster.isValid()) return 0.0;

        AbilityData data = ctx.commandBuffer.getComponent(ctx.caster, AbilityData.getComponentType());
        if (data == null) return 0.0;

        double stored = data.getNumber(DataKeys.intern(key), 0.0);
        if (stored <= 0.0 || decayPerSecond <= 0f) return Math.max(0.0, stored);

        long now = ctx.store.getExternalData().getWorld().getTick();
        int tps = Math.max(1, ctx.store.getExternalData().getWorld().getTps());
        long last = (long) data.getNumber(DataKeys.intern(key + TOUCH_SUFFIX), now);
        return Math.max(0.0, stored - decayPerSecond * (Math.max(0L, now - last) / (double) tps));
    }

    public static boolean advance(AbilityContext ctx, String key, float step, float decayPerSecond)
    {
        if (ctx.caster == null || !ctx.caster.isValid() || step <= 0f) return false;

        AbilityData data = ctx.ensureComponent(ctx.caster, AbilityData.getComponentType());
        if (data == null) return false;

        int dataKey = DataKeys.intern(key);
        int touchKey = DataKeys.intern(key + TOUCH_SUFFIX);

        long now = ctx.store.getExternalData().getWorld().getTick();
        int tps = Math.max(1, ctx.store.getExternalData().getWorld().getTps());

        double stored = data.getNumber(dataKey, 0.0);
        if (stored > 0.0 && decayPerSecond > 0f)
        {
            long last = (long) data.getNumber(touchKey, now);
            double idleSeconds = Math.max(0L, now - last) / (double) tps;
            stored = Math.max(0.0, stored - decayPerSecond * idleSeconds);
        }

        double value = stored + step;
        data.setNumber(touchKey, now);
        data.setNumber(dataKey, value < 1.0 ? value : 0.0);
        return value >= 1.0;
    }

    /** Stored progress with idle decay charged against it, floored at 0. */
    private double decayed(AbilityData data, long now, int tps, float rate)
    {
        double stored = data.getNumber(dataKey, 0.0);
        if (stored <= 0.0) return 0.0;
        if (rate <= 0f) return stored;

        long last = (long) data.getNumber(touchKey, now);
        double idleSeconds = Math.max(0L, now - last) / (double) Math.max(1, tps);
        return Math.max(0.0, stored - rate * idleSeconds);
    }
}
