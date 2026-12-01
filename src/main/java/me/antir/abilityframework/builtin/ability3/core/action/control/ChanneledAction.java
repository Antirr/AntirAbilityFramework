package me.antir.abilityframework.builtin.ability3.core.action.control;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.state.CostAction;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.program.ProgramBuilder;
import me.antir.abilityframework.builtin.ability3.core.registry.AbilityRegistries;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.cost.IAbilityCost;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * The sustained CHANNEL phase as an action (action-only gate design, replaces the old
 * {@code Phases.Channel} block): MUST sit at the ROOT of a program — like {@code Chargeable},
 * the compiler HOISTS it into the move's {@link AbilityProgram.ChannelSpec} so the cast is
 * driven IN PLACE by the {@code TimelineDriver} on ONE lane runner (windup → channel →
 * payload → recovery keep their single-lane interrupt/queue semantics). A non-root
 * {@code Channeled} is a compile error; a mid-program spawned side-channel is {@code Channel}.
 *
 * <p>This action CLOSES the gate: it is the last thing in {@code OnStart} (which is
 * side-effect-free throughout — guards, {@code Cost} checks — enforced at link time), and the
 * payload that runs when the channel completes is the move's {@code OnExecute}. At runtime the
 * action itself is transparent (the driver reads the hoisted spec).
 *
 * <pre>"OnStart": [ { "Type": "Cost", "Cost": {...} },
 *              { "Type": "Channeled", "Duration": 3.0, "IntervalSeconds": 0.5,
 *                "OnStart": [...], "OnTick": [...], "OnEnd": [...],
 *                "Upkeep": [ {...} ], "Interruptible": true } ],
 * "OnExecute": [ ...payload on completion... ]</pre>
 */
public class ChanneledAction implements Action
{
    private static final IAbilityCost[] NO_COSTS = new IAbilityCost[0];

    public static final BuilderCodec<ChanneledAction> CODEC = BuilderCodec.builder(ChanneledAction.class, ChanneledAction::new)
        .append(new KeyedCodec<>("Duration", ScaledFloat.CODEC, true), (a, v) -> a.duration = v, a -> a.duration)
        .documentation("Channel duration in seconds; scales per level. 0 = until released (held door).").add()
        .append(new KeyedCodec<>("IntervalSeconds", ScaledFloat.CODEC), (a, v) -> a.interval = v, a -> a.interval)
        .documentation("Seconds between OnTick pulses.").add()
        .append(new KeyedCodec<>("OnStart", ActionList.CODEC), (a, v) -> a.onStart = v, a -> a.onStart).add()
        .append(new KeyedCodec<>("OnTick", ActionList.CODEC), (a, v) -> a.onTick = v, a -> a.onTick).add()
        .append(new KeyedCodec<>("OnEnd", ActionList.CODEC), (a, v) -> a.onEnd = v, a -> a.onEnd)
        .documentation("Runs when the channel stops for ANY reason — completion, release, or interrupt. The cleanup hook.").add()
        .append(new KeyedCodec<>("Interruptible", Codec.BOOLEAN), (a, v) -> a.interruptible = v, a -> a.interruptible).add()
        .append(new KeyedCodec<>("Upkeep", new ArrayCodec<>(AbilityRegistries.COSTS, IAbilityCost[]::new)), (a, v) -> a.upkeep = v, a -> a.upkeep)
        .documentation("LEGACY, being migrated out: per-pulse costs. Author a Cost action at the head of OnTick "
                + "instead — a pulse whose body cannot pay ends the channel exactly the same way, and the cost is "
                + "then positioned and priced like every other action. Compiled into that shape at link.").add()
        .append(new KeyedCodec<>("Fork", Codec.STRING), (a, v) -> a.fork = v != null ? v : "", a -> a.fork)
        .documentation("Ability fired as a one-shot when a manual cast button is pressed while this channel is "
                + "active (the native Wielding Forks.Primary — a guard bash). The channel keeps running.").add()
        .build();

    private ScaledFloat duration = ScaledFloat.of(0.0f);
    private ScaledFloat interval = ScaledFloat.of(1.0f);
    private ActionList onStart = ActionList.EMPTY;
    private ActionList onTick = ActionList.EMPTY;
    private ActionList onEnd = ActionList.EMPTY;
    private boolean interruptible = true;
    private IAbilityCost[] upkeep = NO_COSTS;
    private String fork = "";

    /** Set by the compiler's root scan; a Channeled that was never hoisted is mis-nested. */
    private boolean hoisted;

    public ChanneledAction() {}

    // ---- code-authoring fluent setters ----------------------------------------------------------
    public ChanneledAction duration(float seconds) { this.duration = ScaledFloat.of(seconds); return this; }
    public ChanneledAction duration(ScaledFloat seconds) { this.duration = seconds != null ? seconds : ScaledFloat.of(0.0f); return this; }
    public ChanneledAction interval(float seconds) { this.interval = ScaledFloat.of(seconds); return this; }
    public ChanneledAction interruptible(boolean interruptible) { this.interruptible = interruptible; return this; }
    public ChanneledAction upkeep(IAbilityCost... costs) { this.upkeep = costs != null ? costs : NO_COSTS; return this; }
    public ChanneledAction fork(String fork) { this.fork = fork != null ? fork : ""; return this; }
    public ChanneledAction onStart(Action... actions) { this.onStart = ActionList.of(actions); return this; }
    public ChanneledAction onTick(Action... actions) { this.onTick = ActionList.of(actions); return this; }
    public ChanneledAction onEnd(Action... actions) { this.onEnd = ActionList.of(actions); return this; }

    /** Compiler root scan: this Channeled's spec is hoisted into the move metadata. */
    public void markHoisted() {
        hoisted = true;
    }

    /** The hoist bake: the compiled ChannelSpec the move's timeline runs. */
    public AbilityProgram.ChannelSpec toSpec()
    {
        return new AbilityProgram.ChannelSpec(duration, interval, onStart, onTick, onEnd, interruptible, fork);
    }

    public String fork() {
        return fork;
    }

    // ---- ModifierMutator seam (talents inject into the channel's lists on a CLONED asset) -------
    public ActionList onStartList() {
        return onStart;
    }

    public ActionList onTickList() {
        return onTick;
    }

    public void setOnStart(ActionList list) {
        this.onStart = list != null ? list : ActionList.EMPTY;
    }

    public void setOnTick(ActionList list) {
        this.onTick = list != null ? list : ActionList.EMPTY;
    }

    /** Transparent marker: pure at runtime, legal at the gate/payload boundary. */
    @Override
    public boolean sideEffectFree() {
        return true;
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (!hoisted)
            ctx.error("Channeled must sit at the ROOT of a program — its spec hoists onto the move's "
                + "timeline (one lane runner); use the Channel action for a spawned side-channel");
        duration.resolve(ctx, "Duration");
        duration.validateRange(ctx, "Duration", 0.0f, Float.MAX_VALUE);
        interval.resolve(ctx, "IntervalSeconds");
        interval.validateRange(ctx, "IntervalSeconds", 0.01f, Float.MAX_VALUE);
        onStart.link(ctx, "OnStart");
        // LEGACY Upkeep: folded into the head of OnTick BEFORE it links, so the costs link once,
        // as part of the action that now owns them.
        onTick.materialize(ctx, "OnTick");
        onTick = CostAction.foldUpkeep(onTick, upkeep);
        upkeep = NO_COSTS;
        onTick.link(ctx, "OnTick");
        onEnd.link(ctx, "OnEnd");
    }

    @Override
    public void compileChildren(ProgramBuilder builder)
    {
        onStart.compile(builder);
        onTick.compile(builder);
        onEnd.compile(builder);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        // Transparent at runtime: the TimelineDriver drives the hoisted ChannelSpec; by the
        // time the payload (the instructions after this marker) runs, the channel is done.
    }
}
