package me.antir.abilityframework.builtin.ability3.core.action.control;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.core.cast.Cast;
import me.antir.abilityframework.builtin.ability3.core.cast.CastRuntime;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.program.ProgramBuilder;
import me.antir.abilityframework.builtin.ability3.core.program.Segment;
import me.antir.abilityframework.builtin.ability3.core.runner.Lanes;
import me.antir.abilityframework.builtin.ability3.core.runner.RunnerOps;
import me.antir.abilityframework.builtin.ability3.core.runner.RunnerService;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Time-based charge (moves-runners-dispatch design 4.2): a lane-holding wind-up that
 * runs its Actions when the timer fires — no input involved, which is how NPCs cast
 * charged abilities (NpcCaster can't hold buttons). An interrupted windup vanishes
 * silently; a stopped one never runs its Actions.
 *
 * <pre>{ "Type": "Windup", "Seconds": 1.5, "Lane": "Cast", "Interruptible": true, "Actions": [...] }</pre>
 */
public class WindupAction implements Action
{
    public static final BuilderCodec<WindupAction> CODEC = BuilderCodec.builder(WindupAction.class, WindupAction::new)
        .append(new KeyedCodec<>("Seconds", ScaledFloat.CODEC, true), (a, v) -> a.seconds = v, a -> a.seconds).add()
        .append(new KeyedCodec<>("Actions", ActionList.CODEC, true), (a, v) -> a.actions = v, a -> a.actions).add()
        .append(new KeyedCodec<>("Lane", Codec.STRING), (a, v) -> a.laneName = v != null ? v : "", a -> a.laneName).add()
        .append(new KeyedCodec<>("Band", Codec.STRING), (a, v) -> a.bandName = v != null ? v : "", a -> a.bandName).add()
        .append(new KeyedCodec<>("Interruptible", Codec.BOOLEAN), (a, v) -> a.interruptible = v, a -> a.interruptible).add()
        .append(new KeyedCodec<>("LanePolicy", Codec.STRING), (a, v) -> a.lanePolicyName = v != null ? v : "", a -> a.lanePolicyName)
        .documentation("Own-lane occupancy: \"Reject\" (default) or \"Replace\".").add()
        .build();

    private ScaledFloat seconds = ScaledFloat.of(1.0f);
    private ActionList actions = ActionList.EMPTY;
    private String laneName = "";
    private String bandName = "";
    private boolean interruptible = true;
    private String lanePolicyName = "";

    private int lane = Lanes.CAST;
    private int band = Lanes.BAND_DEFAULT;
    private byte lanePolicy = RunnerOps.POLICY_REJECT;
    /** The one-segment plan a spawned wind-up runs: wait, then fire {@code Actions} on completion. */
    private Segment[] plan = Segment.EMPTY_ARRAY;

    @Override
    public void link(LinkContext ctx)
    {
        seconds.resolve(ctx, "Seconds");
        seconds.validateRange(ctx, "Seconds", 0.0f, 3600.0f);
        actions.link(ctx, "Actions");
        lane = laneName.isEmpty() ? Lanes.CAST : Lanes.id(laneName);
        band = Lanes.parseBand(bandName, Lanes.BAND_DEFAULT);
        if (band == Integer.MIN_VALUE)
        {
            ctx.error("unknown Band \"" + bandName + "\"");
            band = Lanes.BAND_DEFAULT;
        }
        if (lanePolicyName.equals("Replace")) lanePolicy = RunnerOps.POLICY_REPLACE;
        else if (!lanePolicyName.isEmpty() && !lanePolicyName.equals("Reject")) ctx.error("LanePolicy must be Reject or Replace");
        // Actions ride OnComplete, not OnEnd: a broken wind-up vanishes silently — nothing was
        // promised yet — and that distinction is exactly what the two lists are.
        plan = new Segment[] {new Segment(Segment.KIND_WINDUP, seconds, null,
            null, null, null, actions, interruptible, false, false)};
    }

    @Override
    public void compileChildren(ProgramBuilder builder)
    {
        actions.compile(builder);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (actions.isEmpty()) return;
        int windupTicks = ctx.secondsToTicks(ctx.scaled(seconds));
        if (windupTicks <= 0)
        {
            actions.run(ctx);
            return;
        }
        // A spawned wind-up is caster-side, lane-taking work — the same shape as the timeline's
        // own wind-up phase — so it is a Cast carrying a one-segment plan, not a runner.
        RunnerService service = ctx.store.getResource(RunnerService.getResourceType());
        Cast cast = service.acquireCast();
        cast.plan = plan;
        cast.lane = lane;
        cast.band = band;
        cast.caster = ctx.caster;
        cast.self = ctx.self;
        cast.program = ctx.program;
        cast.moveIndex = 0;
        cast.slot = ctx.slot;
        cast.level = ctx.level;
        cast.castId = ctx.castId;
        cast.chargeFraction = ctx.chargeFraction;
        cast.chargeLevel = ctx.chargeLevel;
        cast.fromTrigger = ctx.fromTrigger;
        cast.pressOrdinal = ctx.pressOrdinal;
        if (!CastRuntime.beginRunning(ctx, ctx.caster, cast, lanePolicy, windupTicks))
        {
            service.release(cast);
            return;
        }
        ctx.lastStartedAnchor = cast;
    }
}
