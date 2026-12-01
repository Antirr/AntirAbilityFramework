package me.antir.abilityframework.builtin.ability3.core.action.control;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.map.MapCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.ints.IntSet;
import me.antir.abilityframework.builtin.ability3.component.runtime.CastState;
import me.antir.abilityframework.builtin.ability3.component.runtime.Runners;
import me.antir.abilityframework.builtin.ability3.core.cast.Cast;
import me.antir.abilityframework.builtin.ability3.core.cast.CastOps;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.data.Tags;
import me.antir.abilityframework.builtin.ability3.core.runner.Lanes;
import me.antir.abilityframework.builtin.ability3.core.runner.Runner;
import me.antir.abilityframework.builtin.ability3.core.runner.RunnerOps;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

import java.util.HashMap;
import java.util.Map;

/**
 * Stops live runners — the escape-art verb (moves-runners-dispatch design 9): a momentum-stop
 * ability runs {@code {"Type":"StopRunners","Lanes":["Thrown"]}} on itself, a rescue runs it on
 * its targets. Band-gated like the lane algebra: a runner in a higher band than {@code Band}
 * survives. Ending a runner cascades to its dependents as usual — stopping a Grip unwinds the
 * victim's Held.
 *
 * <p>Selection is by LANE, by ABILITY, or both. Lanes alone stopped being enough once a lane
 * meant strictly "only one of me": grouping is what TAGS are for, and this takes the same
 * {@code OnlyTags}/{@code OnlyIds}/{@code UnlessTags} triple {@code AbilityLocks' grants}
 * already uses for locking, tested against the running entry's ability. So "drop all my buffs"
 * is a tag sweep and the buffs need no lane at all:
 *
 * <pre>{ "Type": "StopRunners", "OnlyTags": { "Ability": ["Buff"] } }</pre>
 *
 * <p>Axes NARROW each other: with both a lane list and an ability selector, a runner must match
 * both. Within the ability selector {@code OnlyIds} and {@code OnlyTags} OR together (either one
 * hits), and {@code UnlessTags} exempts whatever it names.
 *
 * <pre>{ "Type": "StopRunners", "Lanes": ["Held"], "On": "Caster", "Band": "ActiveState", "Mode": "Interrupt" }</pre>
 */
public class StopRunnersAction implements Action
{
    private static final String[] NO_STRINGS = new String[0];
    private static final Map<String, String[]> NO_TAGS = Map.of();

    public static final BuilderCodec<StopRunnersAction> CODEC = BuilderCodec.builder(StopRunnersAction.class, StopRunnersAction::new)
        .append(new KeyedCodec<>("Lanes", Codec.STRING_ARRAY), (a, v) -> a.laneNames = v != null ? v : NO_STRINGS, a -> a.laneNames)
        .documentation("Lanes to sweep; omit to select on the ability instead (OnlyTags/OnlyIds).").add()
        .append(new KeyedCodec<>("OnlyTags", new MapCodec<>(Codec.STRING_ARRAY, HashMap::new)), (a, v) -> a.onlyTags = v != null ? v : NO_TAGS, a -> a.onlyTags)
        .documentation("Native-style tag map (e.g. {\"Ability\": [\"Buff\"]}): only runners whose ability carries one "
                + "of these tags are stopped. The grouping axis lanes used to double as.").add()
        .append(new KeyedCodec<>("OnlyIds", Codec.STRING_ARRAY), (a, v) -> a.onlyIds = v != null ? v : NO_STRINGS, a -> a.onlyIds)
        .documentation("Only runners belonging to these exact ability ids (ORs with OnlyTags).").add()
        .append(new KeyedCodec<>("UnlessTags", new MapCodec<>(Codec.STRING_ARRAY, HashMap::new)), (a, v) -> a.unlessTags = v != null ? v : NO_TAGS, a -> a.unlessTags)
        .documentation("Abilities carrying one of these tags are exempt even when selected.").add()
        .append(new KeyedCodec<>("On", Codec.STRING), (a, v) -> a.on = v != null ? v : "", a -> a.on)
        .documentation("\"Caster\" (default) or \"Targets\" — whose runners to stop.").add()
        .append(new KeyedCodec<>("Band", Codec.STRING), (a, v) -> a.bandName = v != null ? v : "", a -> a.bandName)
        .documentation("Interruption authority (named tier or integer; default External — stops anything).").add()
        .append(new KeyedCodec<>("Mode", Codec.STRING), (a, v) -> a.mode = v != null ? v : "", a -> a.mode)
        .documentation("\"Interrupt\" (default — cleanup only) or \"Complete\" (continuation runs).").add()
        .build();

    private String[] laneNames = NO_STRINGS;
    private Map<String, String[]> onlyTags = NO_TAGS;
    private String[] onlyIds = NO_STRINGS;
    private Map<String, String[]> unlessTags = NO_TAGS;
    private String on = "";
    private String bandName = "";
    private String mode = "";

    private int[] lanes = new int[0];
    private transient Tags onlyTagFilter = Tags.EMPTY;
    private transient Tags unlessTagFilter = Tags.EMPTY;
    private int band = Lanes.BAND_EXTERNAL;
    private boolean onTargets;
    private byte reason = RunnerOps.END_INTERRUPT;

    public StopRunnersAction() {}

    /** Code-authoring: {@code new StopRunnersAction("Grip").mode("Complete")}. */
    public StopRunnersAction(String... lanes) { this.laneNames = lanes != null ? lanes : NO_STRINGS; }

    public StopRunnersAction on(String on) { this.on = on != null ? on : ""; return this; }
    public StopRunnersAction band(String band) { this.bandName = band != null ? band : ""; return this; }
    public StopRunnersAction mode(String mode) { this.mode = mode != null ? mode : ""; return this; }

    @Override
    public void link(LinkContext ctx)
    {
        if (laneNames.length == 0 && onlyTags.isEmpty() && onlyIds.length == 0)
            ctx.error("StopRunners selects nothing — give it \"Lanes\", \"OnlyTags\" or \"OnlyIds\"");
        onlyTagFilter = Tags.ofTagMap(onlyTags);
        unlessTagFilter = Tags.ofTagMap(unlessTags);
        lanes = new int[laneNames.length];
        for (int i = 0; i < laneNames.length; i++)
            lanes[i] = Lanes.id(laneNames[i]);
        band = Lanes.parseBand(bandName, Lanes.BAND_EXTERNAL);
        if (band == Integer.MIN_VALUE)
        {
            ctx.error("unknown Band \"" + bandName + "\"");
            band = Lanes.BAND_EXTERNAL;
        }
        if (!on.isEmpty() && !on.equals("Caster") && !on.equals("Targets")) ctx.error("unknown On \"" + on + "\" (Caster|Targets)");
        onTargets = on.equals("Targets");
        if (mode.equals("Complete")) reason = RunnerOps.END_COMPLETE;
        else if (!mode.isEmpty() && !mode.equals("Interrupt")) ctx.error("unknown Mode \"" + mode + "\" (Interrupt|Complete)");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (!onTargets)
        {
            stopOn(ctx, ctx.caster);
            return;
        }
        for (int i = 0; i < ctx.targetCount; i++)
        {
            Ref<EntityStore> target = ctx.targets[i];
            if (target != null && target.isValid()) stopOn(ctx, target);
        }
    }

    /**
     * Sweeps BOTH live containers. The selector is the whole interface — lane, band and ability
     * tags — so nothing authored has to know that a cast timeline and a spawned channel live in
     * different components.
     */
    private void stopOn(AbilityContext ctx, Ref<EntityStore> owner)
    {
        CastState casts = ctx.commandBuffer.getComponent(owner, CastState.getComponentType());
        if (casts != null)
        {
            for (int i = casts.count() - 1; i >= 0; i--)
            {
                if (i >= casts.count()) continue;
                Cast cast = casts.at(i);
                if (cast.isEnding() || cast == ctx.cast || cast.band > band) continue;
                if (lanes.length > 0 && !contains(lanes, cast.lane)) continue;
                if (!selectsAbility(cast.program)) continue;
                CastOps.end(ctx.store, ctx.commandBuffer, owner, casts, cast, reason);
            }
        }
        Runners comp = ctx.commandBuffer.getComponent(owner, Runners.getComponentType());
        if (comp == null || comp.isEmpty()) return;
        for (int i = comp.count() - 1; i >= 0; i--)
        {
            if (i >= comp.count()) continue;
            Runner runner = comp.at(i);
            if (runner.isEnding() || runner == ctx.runner || runner.band > band) continue;
            if (lanes.length > 0 && !contains(lanes, runner.lane)) continue;
            if (!selectsAbility(runner.program)) continue;
            RunnerOps.end(ctx.store, ctx.commandBuffer, owner, comp, runner, reason);
        }
    }

    /**
     * The {@code LockGrant} selector, applied to the entry's own ability: ids and tags OR
     * together (neither authored = every ability), {@code UnlessTags} exempts. An entry with no
     * program — nothing in the framework starts one, but the field is nullable — is left alone
     * whenever an ability selector is authored, since it cannot be shown to match.
     */
    private boolean selectsAbility(AbilityProgram program)
    {
        boolean selecting = onlyIds.length > 0 || !onlyTagFilter.isEmpty();
        if (!selecting && unlessTagFilter.isEmpty()) return true;
        if (program == null) return !selecting;

        IntSet tags = program.tagSet;
        if (unlessTagFilter.containsAny(tags)) return false;
        if (!selecting) return true;
        for (String id : onlyIds)
            if (id.equalsIgnoreCase(program.id)) return true;

        return onlyTagFilter.containsAny(tags);
    }

    private static boolean contains(int[] lanes, int lane)
    {
        for (int candidate : lanes)
            if (candidate == lane) return true;
        return false;
    }
}
