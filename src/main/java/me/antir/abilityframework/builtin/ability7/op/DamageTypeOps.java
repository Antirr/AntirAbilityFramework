package me.antir.abilityframework.builtin.ability7.op;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.EmptyExtraInfo;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.map.MapCodec;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.Formula;
import me.antir.abilityframework.builtin.ability7.runtime.Op;
import me.antir.abilityframework.data.combat.DamageChannel;
import me.antir.abilityframework.data.combat.DamageComposition;
import me.antir.abilityframework.data.combat.DamageProfile;
import org.bson.BsonDocument;
import org.bson.BsonString;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code TypeDamage} / {@code ClearDamageType}: a keyed {@link DamageProfile} grant on each target, which retypes,
 * strengthens and resists every hit it lands (a combat card's included) until lifted. The Ability7 form of gen-4's
 * {@code TypeDamage} action.
 *
 * <pre>
 * { "TypeDamage": { "Source": "flowing_red_scale", "Channel": "Melee", "Primary": "Blood", "Priority": 10,
 *                   "Add": { "Blood": "1 + 0.35 * Level" }, "Percent": { "Blood": "Melee" } } }
 * { "TypeDamage": { "Source": "hardened", "Resist": { "Physical": 2 }, "ResistPercent": { "Fire": -0.5 } } }
 * { "ClearDamageType": "flowing_red_scale" }
 * </pre>
 *
 * {@code Add} is flat points under a cause, {@code Percent} a fraction of everything else on the channel;
 * {@code Resist} / {@code ResistPercent} reduce (negative: a vulnerability). Amounts are read when the op runs.
 * {@code Channel} scopes the whole grant; {@code Priority} decides the primary cause between stances. {@code Source}
 * is the key (default the ability id): the same key replaces. Not persisted: whatever holds the grant re-grants
 * after a relog. Written at the flush.
 */
public final class DamageTypeOps
{
    private DamageTypeOps() {}

    private record Part(String cause, Expr amount, boolean relative, boolean mitigating) {}

    public static final class TypeSpec implements OpSpec
    {
        public static final BuilderCodec<TypeSpec> CODEC = BuilderCodec.builder(TypeSpec.class, TypeSpec::new)
            .append(new KeyedCodec<>("Source", Codec.STRING), (s, v) -> s.source = v, s -> s.source).add()
            .append(new KeyedCodec<>("Channel", Codec.STRING), (s, v) -> s.channel = v, s -> s.channel).add()
            .append(new KeyedCodec<>("Primary", Codec.STRING), (s, v) -> s.primary = v, s -> s.primary).add()
            .append(new KeyedCodec<>("Type", Codec.STRING), (s, v) -> s.type = v, s -> s.type).add()
            .append(new KeyedCodec<>("Priority", Codec.INTEGER), (s, v) -> s.priority = v, s -> s.priority).add()
            .append(new KeyedCodec<>("Add", new MapCodec<>(Formula.CODEC, LinkedHashMap::new, false)), (s, v) -> s.add = v, s -> s.add).add()
            .append(new KeyedCodec<>("Percent", new MapCodec<>(Formula.CODEC, LinkedHashMap::new, false)), (s, v) -> s.percent = v, s -> s.percent).add()
            .append(new KeyedCodec<>("Resist", new MapCodec<>(Formula.CODEC, LinkedHashMap::new, false)), (s, v) -> s.resist = v, s -> s.resist).add()
            .append(new KeyedCodec<>("ResistPercent", new MapCodec<>(Formula.CODEC, LinkedHashMap::new, false)), (s, v) -> s.resistPercent = v, s -> s.resistPercent).add()
            .build();

        String source, channel, primary, type;
        Integer priority;
        Map<String, Formula> add, percent, resist, resistPercent;

        @Override
        public Op link(Linker l)
        {
            BsonDocument body = new BsonDocument();
            if (primary != null) body.put("Primary", new BsonString(l.text(primary)));
            if (type != null) body.put("Type", new BsonString(l.text(type)));
            if (channel != null) body.put("Channel", new BsonString(l.text(channel)));
            DamageComposition types;
            try
            {
                types = body.isEmpty() ? new DamageComposition() : DamageComposition.CODEC.decode(body, EmptyExtraInfo.EMPTY);
            }
            catch (RuntimeException e)
            {
                l.error("TypeDamage: " + e.getMessage());
                return ctx -> true;
            }
            if (types == null) types = new DamageComposition();
            if (!types.unknownCauseIds().isEmpty())
            {
                l.error("TypeDamage: '" + types.unknownCauseIds().get(0) + "' is not a damage cause");
                return ctx -> true;
            }
            String channelId = types.channelId();
            if (channelId != null && DamageChannel.getIndex(channelId) == DamageChannel.ABSENT)
            {
                l.error("'" + channelId + "' is not a damage channel");
                return ctx -> true;
            }

            List<Part> parts = new ArrayList<>(2);
            read(l, add, false, false, parts);
            read(l, percent, true, false, parts);
            read(l, resist, false, true, parts);
            read(l, resistPercent, true, true, parts);

            DamageProfile.Grant base = new DamageProfile.Grant(
                types.hasAuthoredEmission() ? types.emission() : null,
                types.primaryCauseId(),
                channelId,
                priority != null ? priority : 0,
                types.modifiers(),
                DamageProfile.Contribution.EMPTY_ARRAY,
                DamageProfile.Mitigation.EMPTY_ARRAY);
            if (base.isEmpty() && parts.isEmpty())
            {
                l.error("TypeDamage says nothing: write Primary, Type, Add, Percent, Resist or ResistPercent");
                return ctx -> true;
            }
            String fixedSource = source != null ? l.text(source) : null;
            Part[] all = parts.toArray(new Part[0]);
            return (TargetOps.PerTarget) (ctx, t) ->
            {
                String key = fixedSource != null ? fixedSource : (ctx.ability != null ? ctx.ability.id : "ability7");
                DamageProfile.Grant grant = resolve(ctx, base, channelId, all);
                ctx.sinks().later(store ->
                {
                    if (t.isValid()) DamageProfile.grant(store, t, key, grant);
                });
            };
        }

        private static void read(Linker l, Map<String, Formula> block, boolean relative, boolean mitigating, List<Part> parts)
        {
            if (block == null) return;
            for (Map.Entry<String, Formula> e : block.entrySet())
            {
                if (e.getKey().startsWith("$")) continue;
                if (DamageComposition.indexOf(e.getKey()) == DamageComposition.ABSENT)
                {
                    l.error("'" + e.getKey() + "' is not a damage cause");
                    continue;
                }
                parts.add(new Part(e.getKey(), l.expr(e.getValue(), Expr.ZERO), relative, mitigating));
            }
        }

        /** The grant with this run's numbers: a non-positive contribution is dropped, a non-zero mitigation kept. */
        private static DamageProfile.Grant resolve(me.antir.abilityframework.builtin.ability7.runtime.EffectContext ctx, DamageProfile.Grant base,
                                                   String channel, Part[] parts)
        {
            if (parts.length == 0) return base;
            List<DamageProfile.Contribution> contributions = new ArrayList<>(parts.length);
            List<DamageProfile.Mitigation> mitigations = new ArrayList<>(0);
            for (Part p : parts)
            {
                float amount = p.amount().eval(ctx);
                if (p.mitigating())
                {
                    if (amount != 0f) mitigations.add(new DamageProfile.Mitigation(channel, p.cause(), amount, p.relative()));
                }
                else if (amount > 0f) contributions.add(new DamageProfile.Contribution(channel, p.cause(), amount, p.relative()));
            }
            return new DamageProfile.Grant(base.emission(), base.primaryCauseId(), base.primaryChannelId(), base.primaryPriority(),
                base.modifiers(), contributions.toArray(DamageProfile.Contribution.EMPTY_ARRAY),
                mitigations.toArray(DamageProfile.Mitigation.EMPTY_ARRAY));
        }
    }

    /** {@code { "ClearDamageType": "flowing_red_scale" }}: lifts that source's grant from each target. */
    public static final class ClearSpec implements OpSpec
    {
        public static final BuilderCodec<ClearSpec> CODEC = BuilderCodec.builder(ClearSpec.class, ClearSpec::new)
            .append(new KeyedCodec<>("Source", Codec.STRING), (s, v) -> s.source = v, s -> s.source).add()
            .build();

        String source;

        @Override
        public Op link(Linker l)
        {
            String fixedSource = source != null ? l.text(source) : null;
            return (TargetOps.PerTarget) (ctx, t) ->
            {
                String key = fixedSource != null ? fixedSource : (ctx.ability != null ? ctx.ability.id : "ability7");
                ctx.sinks().later(store ->
                {
                    if (t.isValid()) DamageProfile.revoke(store, t, key);
                });
            };
        }
    }
}
