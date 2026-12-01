package me.antir.abilityframework.builtin.ability3.data.asset;

import com.hypixel.hytale.logger.HytaleLogger;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ConstructBehavior;
import it.unimi.dsi.fastutil.ints.IntSets;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.program.ProgramBuilder;
import me.antir.abilityframework.builtin.ability3.core.triggers.EventTrigger;
import me.antir.abilityframework.builtin.ability3.core.triggers.OnTickIntervalTrigger;
import me.antir.abilityframework.builtin.ability3.core.program.ConstructProgram;
import me.antir.abilityframework.builtin.ability3.data.link.LinkResolve;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * The compiled construct table (mirror of AbilityDefinitions): link + flatten
 * each {@link ConstructAsset}, swap the whole map on (re)load. Live constructs keep their
 * captured program. Abstract templates never compile.
 */
public final class ConstructDefinitions
{
    private static final Map<String, ConstructAsset> knownAssets = new ConcurrentHashMap<>();
    private static volatile Map<String, ConstructProgram> programs = Map.of();

    private static final HytaleLogger logger = HytaleLogger.forEnclosingClass();

    private ConstructDefinitions()
    {
    }

    public static void onAssetsLoaded(Map<String, ConstructAsset> loaded)
    {
        for (Map.Entry<String, ConstructAsset> entry : loaded.entrySet()) {
            knownAssets.put(entry.getKey(), entry.getValue());
        }
        recompileAll();
    }

    public static synchronized void recompileAll()
    {
        Map<String, ConstructProgram> next = new HashMap<>();
        int failed = 0;
        for (ConstructAsset asset : knownAssets.values())
        {
            if (asset.isAbstract()) continue;
            ConstructProgram program = compile(asset);
            if (program != null) next.put(program.id, program);
            else failed++;
        }
        programs = next;
        if (!next.isEmpty() || failed > 0)
            logger.at(Level.INFO).log("compiled %d construct program(s)%s", next.size(), failed > 0 ? " (" + failed + " failed)" : "");
    }

    public static ConstructProgram get(String constructId) {
        return programs.get(constructId);
    }

    /** Loaded construct ids, for command feedback. */
    public static java.util.Set<String> ids() {
        return programs.keySet();
    }

    private static ConstructProgram compile(ConstructAsset asset)
    {
        LinkContext ctx = new LinkContext(asset.getId(), Math.max(1, asset.maxLevel));
        // Same as AbilityCompiler: pending action lists decode during this pass, and their
        // field codecs read the ctx through LinkResolve.
        LinkContext previous = LinkResolve.swap(ctx);
        try
        {
            return compileLinked(asset, ctx);
        }
        finally
        {
            LinkResolve.swap(previous);
        }
    }

    private static ConstructProgram compileLinked(ConstructAsset asset, LinkContext ctx)
    {
        asset.lifetimeSeconds.resolve(ctx, "LifetimeSeconds");
        asset.lifetimeSeconds.validateRange(ctx, "LifetimeSeconds", 0.0f, 600.0f);

        asset.onSpawn.link(ctx, "OnSpawn");
        asset.onHitEntity.link(ctx, "OnHitEntity");
        asset.onHitBlock.link(ctx, "OnHitBlock");
        asset.onExpire.link(ctx, "OnExpire");
        asset.onHitBy.link(ctx, "OnHitBy");

        ScaledFloat tickInterval = ScaledFloat.of(0.25f);
        ActionList onTick = ActionList.EMPTY;
        if (asset.onTick != null)
        {
            asset.onTick.intervalSeconds.resolve(ctx, "OnTick.IntervalSeconds");
            asset.onTick.intervalSeconds.validateRange(ctx, "OnTick.IntervalSeconds", 0.01f, 60.0f);
            asset.onTick.actions.link(ctx, "OnTick.Actions");
            tickInterval = asset.onTick.intervalSeconds;
            onTick = asset.onTick.actions;
        }

        if (asset.area != null) { ctx.push("Area"); asset.area.link(ctx); ctx.pop(); }
        if (asset.reservoir != null) { ctx.push("Reservoir"); asset.reservoir.link(ctx); ctx.pop(); }
        if (asset.blockStructure != null) { ctx.push("BlockStructure"); asset.blockStructure.link(ctx); ctx.pop(); }

        ctx.push("Behaviors");
        for (int i = 0; i < asset.behaviors.length; i++)
        {
            ctx.push("[" + i + "]");
            asset.behaviors[i].link(ctx);
            ctx.pop();
        }
        ctx.pop();

        if (ctx.hasErrors())
        {
            for (String error : ctx.errors()) logger.at(Level.SEVERE).log("construct link error: %s", error);
            return null;
        }

        ProgramBuilder builder = new ProgramBuilder();
        asset.onSpawn.compile(builder);
        asset.onHitEntity.compile(builder);
        asset.onHitBlock.compile(builder);
        asset.onExpire.compile(builder);
        asset.onHitBy.compile(builder);
        onTick.compile(builder);
        if (asset.area != null) asset.area.compileChildren(builder);
        if (asset.reservoir != null) asset.reservoir.compileChildren(builder);
        // Behaviors flatten their own authored action lists into the same instruction array
        // (a Barrier behavior's OnCollapse, a SureHit behavior's OnOccupant, ...).
        for (ConstructBehavior behavior : asset.behaviors) behavior.compileChildren(builder);

        AbilityProgram carrier = new AbilityProgram("construct:" + asset.getId(), Math.max(1, asset.maxLevel),
            IntSets.EMPTY_SET, builder.build(), ActionList.EMPTY,
            ScaledFloat.of(0.0f), 1, false, false, new EventTrigger[0], new OnTickIntervalTrigger[0], Map.of(), "",
            ScaledFloat.of(0.0f), null, null);

        ConstructProgram program = new ConstructProgram(asset.getId(), Math.max(1, asset.maxLevel), carrier);
        program.model = asset.model;
        program.models = asset.models != null ? asset.models : new String[0];
        program.scale = asset.scale;
        program.hitBox = asset.hitBox;
        program.setModelPool(asset.modelVariants, asset.scaleVariance);
        program.lifetimeSeconds = asset.lifetimeSeconds;
        program.suspendable = asset.suspendable;
        program.onSpawn = asset.onSpawn;
        program.onTick = onTick;
        program.tickIntervalSeconds = tickInterval;
        program.onHitEntity = asset.onHitEntity;
        program.onHitBlock = asset.onHitBlock;
        program.onExpire = asset.onExpire;
        program.onHitBy = asset.onHitBy;
        program.behaviors = asset.behaviors;
        program.area = asset.area;
        program.blockStructure = asset.blockStructure;
        program.reservoir = asset.reservoir;
        program.initialData = asset.initialData;
        for (ConstructBehavior behavior : asset.behaviors)
            if (behavior.ownsLifecycle()) program.ownsLifecycle = true;
        // Prototypes capture their runtime flyweight (compiled program, sibling behaviors) last.
        for (ConstructBehavior behavior : asset.behaviors) behavior.bake(program);
        return program;
    }
}
