package me.antir.abilityframework.builtin.ability.data.actions.phase;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.components.PendingAttach;
import me.antir.abilityframework.builtin.ability.data.standing.PulseDefs;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.StandingWork;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.ActionList;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.function.IntConsumer;

/**
 * Work that keeps happening after the cast that started it is over.
 *
 * <pre>
 * { "Pulse": { "Id": "Upkeep", "Interval": 2.5,
 *              "Do":   [ { "Resources": { "Stat": { "Stat": "CursedEnergy", "Amount": 3 } } } ],
 *              "Fail": [ { "Notify": "Reinforcement collapsed" } ] } }
 *
 * { "StopPulse": "Upkeep" }
 * </pre>
 *
 * Installs a standing row on the caster and returns immediately, so unlike a {@code Channel} it
 * neither holds the live cast nor ends on release.
 *
 * <ul>
 * <li>Each beat is its own execution against the enclosing move's program, so live values
 *     ({@code Attribute.Output}) are read fresh and {@code @Params} mean the same thing.</li>
 * <li>Stops when the body stops (running {@code Fail}; an upkeep is a {@code Resources} at the head
 *     of {@code Do}), on {@code StopPulse}, or silently when its ability is gone. Interrupts cannot
 *     reach it.</li>
 * </ul>
 */
public final class Pulse implements IAction
{
    /** {@code abilityId#Id}, the key of the row and of {@link PulseDefs}. */
    private final String key;
    private final String abilityId;
    private final String moveName;
    private final Value interval;
    private final boolean delayFirst;

    /**
     * Also held in {@link PulseDefs}; kept here so {@link #declare} reaches the keys the beat writes
     * (the defs table is never walked by the program).
     */
    private final ActionList body;
    private final ActionList onStop;

    public Pulse(String key, String abilityId, String moveName, Value interval, boolean delayFirst,
                 ActionList body, ActionList onStop)
    {
        this.key = key;
        this.abilityId = abilityId;
        this.moveName = moveName;
        this.interval = interval;
        this.delayFirst = delayFirst;
        this.body = body;
        this.onStop = onStop;
    }

    // ======================== AUTHORING ========================
    /** {@code { "Pulse": { "Id": "Upkeep", "Interval": 2.5, "Do": [ … ], "Fail": [ … ] } }}. */
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        if (config == null)
        {
            out.error("Pulse", "expects an object with an Id, an Interval and a Do");
            return;
        }

        String id = Bson.str(config, "Id", "");
        if (id == null || id.isEmpty())
        {
            out.error("Id", "a pulse needs an id — it is what stops it again, and what keeps a second"
                + " press from installing a second copy");
            return;
        }
        if (!Bson.has(config, "Interval"))
        {
            out.error("Interval", "a pulse needs a rate to beat at");
            return;
        }

        // Not CERTAIN (unlike a channel's pulse): a beat's price is paid later in its own execution
        // and must not gate turning the stance on.
        ActionList beat = out.block(Bson.get(config, "Do"), "Do");
        if (beat.isEmpty())
        {
            out.error("Do", "a pulse with no body would bill nothing forever");
            return;
        }
        ActionList onStop = out.block(Bson.get(config, "Fail"), "Fail");

        String key = PulseDefs.key(out.abilityId(), id);
        PulseDefs.define(key, new PulseDefs.PulseDef(id, beat, onStop));

        out.emit(new Pulse(key, out.abilityId(), out.moveName(),
            out.value(Bson.get(config, "Interval"), "Pulse.Interval", 1.0f),
            Bson.bool(config, "DelayFirst", true), beat, onStop));
    }

    /** {@code { "StopPulse": "Upkeep" }}. */
    public static void compileStop(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        String id = Bson.asString(body);
        if (id == null || id.isEmpty())
        {
            out.error("StopPulse", "names the Id of the pulse to stop");
            return;
        }
        out.emit(new Stop(PulseDefs.key(out.abilityId(), id)));
    }

    @Override
    public void declare(IntConsumer out)
    {
        this.body.declare(out);
        this.onStop.declare(out);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> caster = ctx.getCasterRef();
        if (caster == null || !caster.isValid()) return;

        int ticks = Math.max(1, ctx.ticks(this.interval.get(ctx)));
        StandingWork work = PendingAttach.attach(ctx.getStore(), caster,
            StandingWork.getComponentType(), StandingWork::new, ctx.tick());
        if (work == null) return;

        work.installPulse(this.key, this.abilityId, this.moveName, ticks, ctx.getLevel(),
            ctx.tick(), this.delayFirst);
    }

    /** {@code StopPulse}. */
    public static final class Stop implements IAction
    {
        private final String key;

        public Stop(String key) {
            this.key = key;
        }

        @Override
        public void execute(AbilityContext ctx)
        {
            if (ctx.probing) return;

            Ref<EntityStore> caster = ctx.getCasterRef();
            if (caster == null || !caster.isValid()) return;

            // find, not attach: a teardown must never add the component.
            StandingWork work = PendingAttach.find(ctx.getStore(), caster,
                StandingWork.getComponentType(), ctx.tick());
            if (work != null) work.removePulse(this.key);
        }
    }
}
