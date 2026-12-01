package me.antir.abilityframework.builtin.ability.data.actions.phase;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.components.PendingAttach;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.StandingWork;
import me.antir.abilityframework.builtin.ability.data.standing.TaskDefs;
import me.antir.abilityframework.builtin.ability.data.standing.TaskRow;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.ActionList;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.keys.DataKey;
import me.antir.abilityframework.builtin.ability.data.keys.DeclaredKeys;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.builtin.ability.systems.StandingSystems;
import me.antir.abilityframework.data.asset.Bson;
import org.bson.BsonArray;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;

/**
 * Work that takes time, happens on its own, and ENDS.
 *
 * <pre>
 * { "Task": { "Id": "Construction", "Seconds": "$Construct.Seconds", "Queue": 4,
 *             "Carry": [ "Construct.*" ],
 *             "OnStart":    [ { "Resources": { "Stat": { "Stat": "CursedEnergy",
 *                                                        "Amount": "$Construct.Cost" } } } ],
 *             "OnComplete": [ { "GiveItem": { "Item": "$Construct.Item",
 *                                             "Count": "$Construct.Count" } } ],
 *             "OnFail":     [ { "Notify": "Not enough cursed energy" } ],
 *             "OnCancel":   [ { "ModifyStat": { "Stat": "CursedEnergy",
 *                                               "Amount": "$Construct.Cost" } } ] } }
 *
 * { "CancelTask": "Construction" }
 * </pre>
 *
 * Timed work set going: a queued row on the owner that ticks on the world clock, survives a relog,
 * and runs {@code OnComplete} when it lands. The press returns immediately (unlike a {@code Charge}
 * or {@code Channel}, which hold the live cast).
 *
 * <ul>
 * <li>{@code Queue}: rows this id may hold, running one included (default 1). A full queue sets
 *     {@code worked} false rather than stopping the cast.</li>
 * <li>{@code OnStart} runs when a row reaches the head, not when queued, so it is where the price
 *     belongs.</li>
 * <li>{@code Carry}: notes and declared data keys snapshotted at the press and restored into every
 *     body; a trailing {@code *} matches a prefix. Lets {@code OnCancel} refund exactly.</li>
 * <li>{@code Reclock}: re-resolve {@code Seconds} at the head, after {@code OnStart}.</li>
 * </ul>
 */
public final class Task implements IAction
{
    /** {@code abilityId#Id}, the key of the row and of {@link TaskDefs}. */
    private final String key;
    private final String abilityId;
    private final String moveName;
    private final Value seconds;

    /** Read at the press. */
    private final Value queueLimit;

    /** A name ending in {@code *} is a prefix. */
    private final String[] carry;

    /**
     * Also held in {@link TaskDefs}; kept here so {@link #declare} reaches the keys the bodies write
     * (the defs table is never walked by the program).
     */
    private final ActionList onStart;
    private final ActionList onComplete;
    private final ActionList onFail;
    private final ActionList onCancel;

    public Task(String key, String abilityId, String moveName, Value seconds, Value queueLimit,
                String[] carry, ActionList onStart, ActionList onComplete, ActionList onFail,
                ActionList onCancel)
    {
        this.key = key;
        this.abilityId = abilityId;
        this.moveName = moveName;
        this.seconds = seconds;
        this.queueLimit = queueLimit;
        this.carry = carry;
        this.onStart = onStart;
        this.onComplete = onComplete;
        this.onFail = onFail;
        this.onCancel = onCancel;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        if (config == null)
        {
            out.error("Task", "expects an object with an Id, a Seconds and an OnComplete");
            return;
        }

        String id = Bson.str(config, "Id", "");
        if (id == null || id.isEmpty())
        {
            out.error("Id", "a task needs an id — it is what cancels it again, what a queue is kept"
                + " under, and what a HUD reads it by");
            return;
        }
        if (!Bson.has(config, "Seconds"))
        {
            out.error("Seconds", "a task needs a duration; work that lands instantly is just the"
                + " instructions you would have put in OnComplete");
            return;
        }

        ActionList onComplete = out.block(Bson.get(config, "OnComplete"), "OnComplete");
        if (onComplete.isEmpty())
        {
            out.error("OnComplete", "a task with nothing to do when it lands would occupy a queue"
                + " slot to produce nothing");
            return;
        }

        // Not hoisted to the gate: OnStart pays when the row reaches the head, possibly much later.
        ActionList onStart = out.block(Bson.get(config, "OnStart"), "OnStart");
        ActionList onFail = out.block(Bson.get(config, "OnFail"), "OnFail");
        ActionList onCancel = out.block(Bson.get(config, "OnCancel"), "OnCancel");

        Value seconds = out.value(Bson.get(config, "Seconds"), "Task.Seconds", 1.0f);
        boolean reclock = Bson.bool(config, "Reclock", false);

        String key = TaskDefs.key(out.abilityId(), id);
        TaskDefs.define(key, new TaskDefs.TaskDef(id, seconds, reclock, onStart, onComplete, onFail, onCancel));

        out.emit(new Task(key, out.abilityId(), out.moveName(), seconds,
            out.value(Bson.get(config, "Queue"), "Task.Queue", 1.0f), carryNames(Bson.get(config, "Carry")),
            onStart, onComplete, onFail, onCancel));
    }

    /** {@code "Carry": "Construct.*"} or {@code "Carry": [ "Construct.Item", "Construct.Cost" ]}. */
    private static String[] carryNames(@Nullable BsonValue authored)
    {
        if (authored == null || authored.isNull()) return new String[0];
        if (authored.isString()) return new String[] { authored.asString().getValue() };
        if (!authored.isArray()) return new String[0];

        BsonArray array = authored.asArray();
        List<String> names = new ArrayList<>(array.size());
        for (BsonValue value : array)
        {
            if (value != null && value.isString() && !value.asString().getValue().isEmpty())
                names.add(value.asString().getValue());
        }
        return names.toArray(new String[0]);
    }

    /** {@code { "CancelTask": "Construction" }}, or an object with {@code At} naming one queue position. */
    public static void compileCancel(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        String id = Bson.isScalar(body) ? Bson.asString(body) : Bson.str(Bson.asDoc(body), "Id", "");
        if (id == null || id.isEmpty())
        {
            out.error("CancelTask", "names the Id of the task to cancel");
            return;
        }

        BsonDocument config = Bson.asDoc(body);
        // -1: every row of the id.
        int at = config != null && Bson.has(config, "At") ? Bson.i(config, "At", 0) : -1;
        out.emit(new Cancel(TaskDefs.key(out.abilityId(), id), at));
    }

    @Override
    public void declare(IntConsumer out)
    {
        this.onStart.declare(out);
        this.onComplete.declare(out);
        this.onFail.declare(out);
        this.onCancel.declare(out);
    }

    // ======================== RUNTIME ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> caster = ctx.getCasterRef();
        if (caster == null || !caster.isValid()) return;

        StandingWork work = PendingAttach.attach(ctx.getStore(), caster,
            StandingWork.getComponentType(), StandingWork::new, ctx.tick());
        if (work == null) return;

        // Full: worked stays false and the file decides what that means.
        if (work.depth(this.key) >= Math.max(1, Math.round(this.queueLimit.get(ctx)))) return;

        TaskRow row = new TaskRow(this.key, this.abilityId, this.moveName, ctx.getLevel(),
            this.seconds.get(ctx));
        row.carry(carriedNotes(ctx), carriedNumbers(ctx));
        work.enqueue(row);

        ctx.worked = true;
    }

    /** Carried notes, or null (not an empty map) when nothing matched. */
    @Nullable
    private Map<String, String> carriedNotes(AbilityContext ctx)
    {
        Map<String, String> notes = ctx.notes();
        if (this.carry.length == 0 || notes == null || notes.isEmpty()) return null;

        Map<String, String> out = new LinkedHashMap<>(4);
        for (Map.Entry<String, String> entry : notes.entrySet())
        {
            if (matches(entry.getKey())) out.put(entry.getKey(), entry.getValue());
        }
        return out.isEmpty() ? null : out;
    }

    /** Carried numbers. Only keys the ability declares have slots, so only those can be carried. */
    @Nullable
    private Map<String, Float> carriedNumbers(AbilityContext ctx)
    {
        if (this.carry.length == 0) return null;

        DeclaredKeys declared = ctx.declaredKeys();
        if (declared.isEmpty()) return null;

        Map<String, Float> out = new LinkedHashMap<>(4);
        for (int slot = 0; slot < declared.count(); slot++)
        {
            DataKey key = AbilityVocabulary.key(declared.keyIdAt(slot));
            if (key == null || !matches(key.name())) continue;
            out.put(key.name(), ctx.get(key));
        }
        return out.isEmpty() ? null : out;
    }

    private boolean matches(String name)
    {
        for (String pattern : this.carry)
        {
            if (pattern.endsWith("*"))
            {
                if (name.startsWith(pattern.substring(0, pattern.length() - 1))) return true;
            }
            else if (pattern.equals(name)) return true;
        }
        return false;
    }

    /** {@code CancelTask}. */
    public static final class Cancel implements IAction
    {
        private final String key;

        /** Queue position, or -1 for all of it. */
        private final int at;

        public Cancel(String key, int at)
        {
            this.key = key;
            this.at = at;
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
            if (work == null) return;

            ctx.worked = StandingSystems.cancel(ctx.getStore(), caster, work, this.key, this.at,
                ctx.tick(), ctx.tps()) > 0;
        }
    }
}
