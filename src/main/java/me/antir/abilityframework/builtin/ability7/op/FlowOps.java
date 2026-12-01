package me.antir.abilityframework.builtin.ability7.op;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.bundle.RawBsonArrayCodec;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.compile.CompiledAbility;
import me.antir.abilityframework.builtin.ability7.compile.CompiledMove;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.component.Owned;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.Formula;
import me.antir.abilityframework.builtin.ability7.runtime.A7World;
import me.antir.abilityframework.builtin.ability7.runtime.CastToken;
import me.antir.abilityframework.builtin.ability7.runtime.Casts;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import me.antir.abilityframework.builtin.ability7.runtime.Op;
import org.bson.BsonValue;

import java.util.ArrayList;
import java.util.List;

/**
 * Time inside a hook, without parking the cast.
 *
 * <pre>
 * { "After": { "Seconds": 0.8, "Run": [ { "Damage": "Ratio" }, { "Effect": "Cleave_Cut" } ] } }
 * </pre>
 *
 * {@code Run} happens {@code Seconds} later with the targets this block holds NOW: what was measured
 * is what is hit, so walking out of reach in the beat does not save you and walking in does not catch
 * you. It runs in the same frame kind (the caster's ability, or the entity), sees its params and vars
 * as they are then, and reads {@code Charge} as it was. It belongs to the cast: a dispel kills it, and
 * the move's {@code OnSettled} waits for it. A target that died or left the world is dropped; with none
 * left the run still happens (a {@code Stop} in it can test {@code Found}).
 */
public final class FlowOps
{
    private FlowOps() {}

    public static final class AfterSpec implements OpSpec
    {
        public static final BuilderCodec<AfterSpec> CODEC = BuilderCodec.builder(AfterSpec.class, AfterSpec::new)
            .append(new KeyedCodec<>("Seconds", Formula.CODEC), (s, v) -> s.seconds = v, s -> s.seconds).add()
            .append(new KeyedCodec<>("Run", RawBsonArrayCodec.INSTANCE), (s, v) -> s.run = v, s -> s.run).add()
            .build();

        Formula seconds;
        BsonValue run;

        @Override
        public Op link(Linker l)
        {
            Expr delay = l.expr(seconds, Expr.ZERO);
            List<Op> ops = new ArrayList<>();
            if (run == null || !run.isArray()) l.error("After needs Run, a list of ops");
            else
            {
                l.push("Run");
                l.ops(run.asArray(), ops);
                l.pop();
            }
            Op[] body = ops.toArray(Op[]::new);
            return ctx ->
            {
                schedule(ctx, Math.max(1L, ctx.ticks(delay.eval(ctx))), body);
                return true;
            };
        }
    }

    private static void schedule(EffectContext ctx, long ticks, Op[] body)
    {
        @SuppressWarnings("unchecked")
        Ref<EntityStore>[] targets = new Ref[ctx.targetCount()];
        for (int i = 0; i < targets.length; i++) targets[i] = ctx.targetAt(i);
        Ref<EntityStore> caster = ctx.caster, self = ctx.self;
        boolean entity = ctx.owned != null;
        int abilityIndex = ctx.abilityIndex, move = ctx.move != null ? ctx.move.index : -1, castId = ctx.castId;
        float charge = ctx.charge, chargeTime = ctx.chargeTime, chargeRatio = ctx.chargeRatio, chain = ctx.chain;
        CastToken token = ctx.token;
        boolean joined = Casts.joinQueued(token);
        ctx.world().schedule(ctx.now + ticks, store ->
        {
            try
            {
                if (token == null || token.killed() == null) runLater(store, caster, self, entity, abilityIndex, move, castId, charge, chargeTime,
                    chargeRatio, chain, token, targets, body);
            }
            finally
            {
                Casts.leaveQueued(store, token, joined);
            }
        });
    }

    private static void runLater(Store<EntityStore> store, Ref<EntityStore> caster, Ref<EntityStore> self, boolean entity, int abilityIndex, int move,
                                 int castId, float charge, float chargeTime, float chargeRatio, float chain, CastToken token,
                                 Ref<EntityStore>[] targets, Op[] body)
    {
        A7World world = store.getResource(Ability7.worldType());
        EffectContext ctx = world.acquire();
        try
        {
            if (entity)
            {
                Owned o = self != null && self.isValid() ? store.getComponent(self, Ability7.ownedType()) : null;
                if (o == null || !o.live()) return;
                ctx.entityFrame(store, store, self, o);
            }
            else
            {
                AbilitySet set = caster != null && caster.isValid() ? store.getComponent(caster, Ability7.abilitySetType()) : null;
                int slot = set != null ? set.slotOf(abilityIndex) : -1;
                if (slot < 0) return;
                CompiledAbility ab = set.get(slot).resolved;
                CompiledMove m = ab != null && move >= 0 && move < ab.moves.length ? ab.moves[move] : null;
                ctx.castFrame(store, store, caster, set, slot, m, null, -1);
                ctx.castId = castId;
                ctx.token = token;
                ctx.charge = charge;
                ctx.chargeTime = chargeTime;
                ctx.chargeRatio = chargeRatio;
                ctx.chain = chain;
            }
            ctx.clearTargets();
            for (Ref<EntityStore> t : targets) ctx.addTarget(t);
            for (Op op : body)
            {
                if (!op.run(ctx) || ctx.halted) break;
            }
        }
        finally
        {
            world.release(ctx);
        }
    }
}
