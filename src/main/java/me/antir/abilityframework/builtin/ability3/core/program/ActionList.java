package me.antir.abilityframework.builtin.ability3.core.program;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.codec.schema.SchemaContext;
import com.hypixel.hytale.codec.schema.config.Schema;
import com.hypixel.hytale.codec.util.RawJsonReader;
import me.antir.abilityframework.builtin.ability3.codec.GuardedActionCodec;
import me.antir.abilityframework.builtin.ability3.core.action.control.ChargeableAction;
import me.antir.abilityframework.builtin.ability3.core.action.control.DelayAction;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.link.LinkResolve;
import me.antir.abilityframework.builtin.ability3.core.registry.AbilityRegistries;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import org.bson.BsonArray;
import org.bson.BsonValue;

import java.io.IOException;

/**
 * A JSON action array compiled to an instruction range — (pc, len) into the program's
 * flat instruction array (design doc 4.1). Running a list is a bounded loop, no tree
 * walking and no allocation.
 *
 * <p>DEFERRED DECODE: the codec buffers the raw BSON array and the actions decode at LINK
 * time ({@link #materialize}), when the merged {@code Params} table exists — so field codecs
 * (LinkedEnum/LinkedStrategy/LinkedBool, via {@link LinkResolve}) resolve {@code "@Name"}
 * references during decode and actions hold plain Java types. Encoding a still-pending list
 * re-emits the raw array verbatim, so template {@code @refs} survive clone round-trips.
 *
 * <p>Applies the flat-Delay transform (moves-runners-dispatch design 4.1) at
 * materialization: a mid-list {@code Delay} with no explicit Actions absorbs the remainder
 * of the list as its continuation, so authors keep writing STO-style flat sequences
 * ({@code hit, Delay 0.3, hit, Delay 0.3, hit}) and the runtime model stays uniform.
 */
public final class ActionList
{
    private static final Codec<Action> ELEMENT_CODEC =
        new GuardedActionCodec(AbilityRegistries.ACTIONS);

    public static final Codec<ActionList> CODEC = new ActionListCodec();

    public static final ActionList EMPTY = new ActionList(new Action[0]);

    private Action[] actions;
    /**
     * The raw authored array while PENDING (decoded but not yet materialized); nulled at
     * {@link #materialize} — deliberately NOT retained afterwards. If we ever want to
     * re-link a compiled ability in place (instead of re-reading the asset files), keep
     * this field alive past materialization and re-decode from it.
     */
    private BsonValue raw;
    private int pc = -1;
    private int len;

    public ActionList(Action[] actions)
    {
        this.actions = flatDelayTransform(actions);
    }

    private ActionList(BsonValue raw)
    {
        this.raw = raw;
    }

    /** See class doc. A trailing bare Delay stays a no-op; explicit Actions are untouched. */
    private static Action[] flatDelayTransform(Action[] actions)
    {
        for (int i = 0; i + 1 < actions.length; i++)
        {
            if (actions[i] instanceof DelayAction delay && delay.isBareDelay())
            {
                Action[] rest = java.util.Arrays.copyOfRange(actions, i + 1, actions.length);
                delay.absorbContinuation(new ActionList(rest)); // recursion nests chained delays
                return java.util.Arrays.copyOf(actions, i + 1);
            }
            // A bare root Chargeable absorbs the remainder as its charged payload.
            if (actions[i] instanceof ChargeableAction chargeable && chargeable.isBare())
            {
                Action[] rest = java.util.Arrays.copyOfRange(actions, i + 1, actions.length);
                chargeable.absorbContinuation(new ActionList(rest));
                return java.util.Arrays.copyOf(actions, i + 1);
            }
        }
        return actions;
    }

    public static ActionList of(Action... actions) {
        return actions.length == 0 ? EMPTY : new ActionList(actions);
    }

    /**
     * Concatenates two lists WITHOUT materializing either: both sides re-encode to their
     * BSON form (a pending side re-emits its raw array, @refs intact) and the merged list
     * stays PENDING, decoding later under the variant's link pass. This is the modifier
     * Mutate merge — injected actions may reference the target ability's Params.
     */
    public static ActionList concat(ActionList first, ActionList second)
    {
        if (first.isEmpty()) return second;
        if (second.isEmpty()) return first;
        ExtraInfo extra = ExtraInfo.THREAD_LOCAL.get();
        BsonArray merged = new BsonArray();
        merged.addAll(CODEC.encode(first, extra).asArray());
        merged.addAll(CODEC.encode(second, extra).asArray());
        return new ActionList((BsonValue) merged);
    }

    /**
     * Link-time decode: turns the buffered raw array into live actions with {@code ctx}
     * visible to field codecs (LinkResolve), so {@code @Param} references resolve here.
     * Idempotent; element decode failures become link errors at {@code field[i]}.
     */
    public void materialize(LinkContext ctx, String field)
    {
        if (actions != null) return;
        ctx.push(field);
        materializeHere(ctx);
        ctx.pop();
    }

    /** Materializes at the CURRENT ctx path; null ctx = outside a link pass (errors throw). */
    private void materializeHere(LinkContext ctx)
    {
        if (actions != null) return;
        if (raw == null || !raw.isArray())
        {
            actions = new Action[0];
            raw = null;
            return;
        }
        BsonArray array = raw.asArray();
        ExtraInfo extra = ExtraInfo.THREAD_LOCAL.get();
        java.util.List<Action> decoded = new java.util.ArrayList<>(array.size());
        LinkContext previous = LinkResolve.swap(ctx);
        try
        {
            for (int i = 0; i < array.size(); i++)
            {
                try
                {
                    decoded.add(ELEMENT_CODEC.decode(array.get(i), extra));
                }
                catch (Exception e)
                {
                    if (ctx == null) throw e instanceof RuntimeException re ? re : new RuntimeException(e);
                    ctx.push("[" + i + "]");
                    ctx.error(e.getMessage() != null ? e.getMessage() : e.toString());
                    ctx.pop();
                }
            }
        }
        finally
        {
            LinkResolve.swap(previous);
        }
        actions = flatDelayTransform(decoded.toArray(new Action[0]));
        raw = null;
    }

    /** True while the raw array hasn't materialized yet (no link pass has touched this list). */
    public boolean isPending() {
        return actions == null;
    }

    /**
     * The live actions. A pending list materializes on the spot WITHOUT a link pass —
     * fine for @ref-free trees (modifier-clone surgery); an {@code @Param} reference
     * throws, telling you this read belongs after link.
     */
    public Action[] actions()
    {
        if (actions == null) materializeHere(LinkResolve.context());
        return actions;
    }

    /** True when every element is pure — an And/Or of guards may sit in the gate and be probed. */
    public boolean allSideEffectFree()
    {
        for (Action action : actions())
            if (!action.sideEffectFree()) return false;
        return true;
    }

    public boolean isEmpty() {
        return actions != null ? actions.length == 0 : (raw == null || !raw.isArray() || raw.asArray().isEmpty());
    }

    public int size() {
        return actions().length;
    }

    /** Runs ONLY element {@code index} of this list — an Or-style single alternative; no-op if out of range. */
    public void runAt(AbilityContext ctx, int index)
    {
        if (index >= 0 && index < len)
            ctx.program.run(pc + index, 1, ctx);
    }

    public void link(LinkContext ctx, String field)
    {
        ctx.push(field);
        materializeHere(ctx);
        for (int i = 0; i < actions.length; i++) {
            ctx.push("[" + i + "]");
            actions[i].link(ctx);
            ctx.pop();
        }
        ctx.pop();
    }

    public void compile(ProgramBuilder builder)
    {
        if (actions().length == 0) {
            len = 0;
            return;
        }
        builder.compileBlock(this);
    }

    void setRange(int pc, int len)
    {
        this.pc = pc;
        this.len = len;
    }

    public void run(AbilityContext ctx)
    {
        if (len > 0) {
            ctx.program.run(pc, len, ctx);
        }
    }

    private static final class ActionListCodec implements Codec<ActionList>
    {
        @Override
        public ActionList decode(BsonValue bsonValue, ExtraInfo extraInfo) {
            return new ActionList(bsonValue);
        }

        @Override
        public BsonValue encode(ActionList list, ExtraInfo extraInfo)
        {
            // A pending list round-trips its authored array verbatim (@refs intact).
            if (list.actions == null) return list.raw != null ? list.raw : new BsonArray();
            BsonArray array = new BsonArray(list.actions.length);
            for (Action action : list.actions)
                array.add(ELEMENT_CODEC.encode(action, extraInfo));
            return array;
        }

        @Override
        public ActionList decodeJson(RawJsonReader reader, ExtraInfo extraInfo) throws IOException {
            return new ActionList(RawJsonReader.readBsonValue(reader));
        }

        @Override
        public Schema toSchema(SchemaContext context) {
            return new com.hypixel.hytale.codec.codecs.array.ArrayCodec<>(ELEMENT_CODEC, Action[]::new).toSchema(context);
        }
    }
}
