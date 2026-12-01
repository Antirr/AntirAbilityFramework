package me.antir.abilityframework.builtin.ability7.op;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.asset.A7AbilityAsset;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.core.progression.Progression;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.Formula;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import me.antir.abilityframework.builtin.ability7.runtime.Op;

import javax.annotation.Nullable;
import java.util.function.BiConsumer;

/**
 * Progression from inside a hook: experience, levels, learning, sightings and triggers. Each goes
 * through {@link Progression}, so the receiving ability's hooks and notices run as they would for
 * play. {@code Ability} defaults to the ability running the hook; {@code To} picks who receives it.
 *
 * <pre>
 * { "GrantXp": 5 }                                         the running ability, on Self
 * { "GrantXp": { "Amount": "2 + Found", "Ability": "A7_Reverse_Technique" } }
 * { "GrantLevels": { "Ability": "A7_Pull_Orb", "Amount": 1 } }
 * { "Learn": "A7_Domain_Field" }                       bypasses its Unlock entirely
 * { "Learn": { "Ability": "X", "Level": 3, "Equip": true, "To": "Targets" } }
 * { "Witness": "A7_Domain_Field" }                     the targets count as having been on the receiving end
 * { "Trigger": "NearDeath" }                               raises an unlock trigger on Self
 * </pre>
 */
public final class ProgressOps
{
    private ProgressOps() {}

    private static final int SELF = 0, TARGETS = 1, OWNER = 2;

    private static int to(@Nullable String to, int fallback, Linker l)
    {
        if (to == null) return fallback;
        return switch (to)
        {
            case "Self" -> SELF;
            case "Targets" -> TARGETS;
            case "Owner", "Caster" -> OWNER;
            default ->
            {
                l.error("To must be Self, Targets or Owner");
                yield fallback;
            }
        };
    }

    /** Each recipient, with {@code ctx.target} set to it so formulas can read {@code Target.*}. */
    private static void each(EffectContext ctx, int to, BiConsumer<EffectContext, Ref<EntityStore>> body)
    {
        if (to == TARGETS)
        {
            for (int i = 0; i < ctx.targetCount(); i++)
            {
                ctx.target = ctx.targetAt(i);
                body.accept(ctx, ctx.target);
            }
            ctx.target = null;
            return;
        }
        Ref<EntityStore> who = to == OWNER ? ctx.owner : ctx.self;
        if (who != null && who.isValid()) body.accept(ctx, who);
    }

    /** The named ability, or the one running the hook. Null (with an error) when neither exists. */
    @Nullable
    private static String ability(@Nullable String id, Linker l)
    {
        if (id == null) return null;
        if (A7AbilityAsset.getAssetMap().getAsset(id) == null) l.error("unknown ability '" + id + "'");
        return id;
    }

    @Nullable
    private static String running(EffectContext ctx, @Nullable String named)
    {
        if (named != null) return named;
        if (ctx.ability != null) return ctx.ability.id;
        A7AbilityAsset a = ctx.abilityIndex >= 0 ? A7AbilityAsset.getAssetMap().getAsset(ctx.abilityIndex) : null;
        return a != null ? a.getId() : null;
    }

    // ======================== GrantXp ========================
    public static final class GrantXpSpec implements OpSpec
    {
        public static final BuilderCodec<GrantXpSpec> CODEC = BuilderCodec.builder(GrantXpSpec.class, GrantXpSpec::new)
            .append(new KeyedCodec<>("Amount", Formula.CODEC), (s, v) -> s.amount = v, s -> s.amount).add()
            .append(new KeyedCodec<>("Ability", Codec.STRING), (s, v) -> s.ability = v, s -> s.ability).add()
            .append(new KeyedCodec<>("To", Codec.STRING), (s, v) -> s.to = v, s -> s.to).add()
            .build();

        Formula amount;
        String ability, to;

        @Override
        public Op link(Linker l)
        {
            Expr e = l.expr(amount, Expr.ONE);
            String id = ability(ability, l);
            int who = to(to, SELF, l);
            return ctx ->
            {
                String target = running(ctx, id);
                if (target != null) each(ctx, who, (c, ref) -> Progression.grantXp(c.store, c.access, ref, target, e.eval(c)));
                return true;
            };
        }
    }

    // ======================== GrantLevels ========================
    public static final class GrantLevelsSpec implements OpSpec
    {
        public static final BuilderCodec<GrantLevelsSpec> CODEC = BuilderCodec.builder(GrantLevelsSpec.class, GrantLevelsSpec::new)
            .append(new KeyedCodec<>("Amount", Formula.CODEC), (s, v) -> s.amount = v, s -> s.amount).add()
            .append(new KeyedCodec<>("ToLevel", Formula.CODEC), (s, v) -> s.toLevel = v, s -> s.toLevel).add()
            .append(new KeyedCodec<>("Ability", Codec.STRING), (s, v) -> s.ability = v, s -> s.ability).add()
            .append(new KeyedCodec<>("To", Codec.STRING), (s, v) -> s.to = v, s -> s.to).add()
            .build();

        Formula amount, toLevel;
        String ability, to;

        @Override
        public Op link(Linker l)
        {
            Expr add = l.expr(amount, Expr.ONE);
            Expr target = l.optionalExpr(toLevel);
            String id = ability(ability, l);
            int who = to(to, SELF, l);
            return ctx ->
            {
                String named = running(ctx, id);
                if (named == null) return true;
                each(ctx, who, (c, ref) ->
                {
                    if (target != null)
                    {
                        // A floor, never a demotion: the level only moves up to it.
                        var set = Progression.currentSet(c.store, c.access, ref);
                        int slot = set != null ? set.slotOf(named) : -1;
                        int want = Math.round(target.eval(c));
                        if (slot >= 0 && want > set.get(slot).level) Progression.setLevel(c.store, c.access, ref, named, want);
                    }
                    else Progression.grantLevels(c.store, c.access, ref, named, Math.round(add.eval(c)));
                });
                return true;
            };
        }
    }

    // ======================== Learn ========================
    public static final class LearnSpec implements OpSpec
    {
        public static final BuilderCodec<LearnSpec> CODEC = BuilderCodec.builder(LearnSpec.class, LearnSpec::new)
            .append(new KeyedCodec<>("Ability", Codec.STRING), (s, v) -> s.ability = v, s -> s.ability).add()
            .append(new KeyedCodec<>("Level", Codec.INTEGER), (s, v) -> s.level = v, s -> s.level).add()
            .append(new KeyedCodec<>("Equip", Codec.BOOLEAN), (s, v) -> s.equip = v, s -> s.equip).add()
            .append(new KeyedCodec<>("Message", Codec.STRING), (s, v) -> s.message = v, s -> s.message).add()
            .append(new KeyedCodec<>("To", Codec.STRING), (s, v) -> s.to = v, s -> s.to).add()
            .build();

        String ability, message, to;
        Integer level;
        Boolean equip;

        @Override
        public Op link(Linker l)
        {
            if (ability == null) l.error("Learn names the ability: { \"Learn\": \"X\" }");
            String id = ability(ability, l);
            int lvl = level != null ? Math.max(1, level) : 1;
            boolean eq = equip != null && equip;
            String msg = l.text(message);
            int who = to(to, SELF, l);
            return ctx ->
            {
                if (id != null) each(ctx, who, (c, ref) -> Progression.learn(c.store, c.access, ref, id, lvl, eq, msg));
                return true;
            };
        }
    }

    // ======================== Witness ========================
    public static final class WitnessSpec implements OpSpec
    {
        public static final BuilderCodec<WitnessSpec> CODEC = BuilderCodec.builder(WitnessSpec.class, WitnessSpec::new)
            .append(new KeyedCodec<>("Ability", Codec.STRING), (s, v) -> s.ability = v, s -> s.ability).add()
            .append(new KeyedCodec<>("Times", Codec.INTEGER), (s, v) -> s.times = v, s -> s.times).add()
            .append(new KeyedCodec<>("To", Codec.STRING), (s, v) -> s.to = v, s -> s.to).add()
            .build();

        String ability, to;
        Integer times;

        @Override
        public Op link(Linker l)
        {
            String id = ability(ability, l);
            int n = times != null ? Math.max(1, times) : 1;
            int who = to(to, TARGETS, l);
            return ctx ->
            {
                String named = running(ctx, id);
                if (named == null) return true;
                int index = A7AbilityAsset.getAssetMap().getIndex(named);
                each(ctx, who, (c, ref) -> Progression.witness(c.store, c.access, ref, named, index, n, false));
                return true;
            };
        }
    }

    // ======================== Trigger ========================
    public static final class TriggerSpec implements OpSpec
    {
        public static final BuilderCodec<TriggerSpec> CODEC = BuilderCodec.builder(TriggerSpec.class, TriggerSpec::new)
            .append(new KeyedCodec<>("Name", Codec.STRING), (s, v) -> s.name = v, s -> s.name).add()
            .append(new KeyedCodec<>("To", Codec.STRING), (s, v) -> s.to = v, s -> s.to).add()
            .build();

        String name, to;

        @Override
        public Op link(Linker l)
        {
            String n = l.text(name);
            if (n == null || n.isEmpty()) l.error("Trigger needs a Name");
            int who = to(to, SELF, l);
            return ctx ->
            {
                if (n != null && !n.isEmpty()) each(ctx, who, (c, ref) -> Progression.trigger(c.store, c.access, ref, n));
                return true;
            };
        }
    }
}
