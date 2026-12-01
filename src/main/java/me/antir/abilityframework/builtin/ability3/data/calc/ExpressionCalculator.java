package me.antir.abilityframework.builtin.ability3.data.calc;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.map.MapCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatValue;
import com.hypixel.hytale.server.core.modules.entitystats.asset.EntityStatType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.Subject;
import me.antir.abilityframework.builtin.ability3.data.expr.Expr;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.attributes.components.EntityAttributeMap;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeType;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeValue;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Evaluates an {@link Expr} formula over runtime values:
 * <pre>{"Type": "Expression",
 *  "Expr": "1 + str * 0.01 + 0.5 * charge",
 *  "Bind": {"str": {"Stat": "Strength"}}}</pre>
 *
 * <p>Built-in variables: {@code level}, {@code maxLevel}, {@code charge} (0..1 charge
 * fraction), {@code chargeLevel} (completed stepped-charge steps), {@code targets} (gathered
 * target count), {@code tick} (the world tick at evaluation, so an absolute deadline is
 * authorable as {@code "tick + 240"}). {@code Bind} adds named reads of a stat, an attribute, or a declared
 * ability var; each binding may set {@code "Subject"} ({@code Caster} default, {@code Target},
 * or {@code Self} — the construct itself inside construct-driven lists, e.g. captured spawn data).
 *
 * <p>Evaluation is allocation-free after first use per thread (worlds tick on their own
 * threads; the env scratch is a ThreadLocal).
 */
public class ExpressionCalculator implements Calculator
{
    private static final String[] BUILTINS = {"level", "maxLevel", "charge", "targets", "chargeLevel", "tick"};

    public static final BuilderCodec<ExpressionCalculator> CODEC = BuilderCodec.builder(ExpressionCalculator.class, ExpressionCalculator::new)
        .append(new KeyedCodec<>("Expr", Codec.STRING, true), (c, v) -> c.expression = v, c -> c.expression).add()
        .append(new KeyedCodec<>("Bind", new MapCodec<>(Binding.CODEC, LinkedHashMap::new)), (c, v) -> c.bind = v, c -> c.bind)
        .documentation("Named runtime reads usable as variables in Expr.").add()
        .build();

    private String expression = "";
    private Map<String, Binding> bind = new LinkedHashMap<>();

    /** Code-side inline form: an expression over the built-in variables only (no Bind). */
    public static ExpressionCalculator of(String expression)
    {
        ExpressionCalculator calculator = new ExpressionCalculator();
        calculator.expression = expression;
        return calculator;
    }

    private transient Expr parsed;
    private transient Binding[] bindings = new Binding[0];
    private transient ThreadLocal<double[]> scratch;

    @Override
    public void link(LinkContext ctx)
    {
        String[] varNames = new String[BUILTINS.length + bind.size()];
        System.arraycopy(BUILTINS, 0, varNames, 0, BUILTINS.length);
        bindings = new Binding[bind.size()];
        int slot = BUILTINS.length;
        for (Map.Entry<String, Binding> entry : bind.entrySet())
        {
            String name = entry.getKey();
            for (String builtin : BUILTINS)
                if (builtin.equals(name)) ctx.error("Bind name '" + entry.getKey() + "' shadows a built-in variable");

            varNames[slot] = name;
            bindings[slot - BUILTINS.length] = entry.getValue();
            entry.getValue().link(ctx, entry.getKey());
            slot++;
        }
        ctx.push("Expr");
        try
        {
            parsed = Expr.parse(expression, varNames);
        }
        catch (IllegalArgumentException e)
        {
            ctx.error(e.getMessage());
        }
        finally
        {
            ctx.pop();
        }
        int envSize = varNames.length;
        scratch = ThreadLocal.withInitial(() -> new double[envSize]);
    }

    @Override
    public float compute(AbilityContext ctx, Ref<EntityStore> target)
    {
        if (parsed == null) return 0.0f;

        double[] env = scratch.get();
        env[0] = ctx.level;
        env[1] = ctx.program.maxLevel;
        env[2] = ctx.chargeFraction;
        env[3] = ctx.targetCount;
        env[4] = ctx.chargeLevel;
        env[5] = ctx.tick();
        for (int i = 0; i < bindings.length; i++)
            env[BUILTINS.length + i] = bindings[i].read(ctx, target);

        return (float) parsed.eval(env);
    }

    /** One named runtime read: exactly one of Stat / Attribute / Var. */
    public static final class Binding
    {
        public static final BuilderCodec<Binding> CODEC = BuilderCodec.builder(Binding.class, Binding::new)
            .append(new KeyedCodec<>("Stat", Codec.STRING), (b, v) -> b.statId = v, b -> b.statId).add()
            .append(new KeyedCodec<>("Attribute", Codec.STRING), (b, v) -> b.attributeId = v, b -> b.attributeId).add()
            .append(new KeyedCodec<>("Var", Codec.STRING), (b, v) -> b.var = v, b -> b.var).add()
            .append(new KeyedCodec<>("Subject", Subject.CODEC), (b, v) -> b.subject = v, b -> b.subject).add()
            .build();

        private String statId;
        private String attributeId;
        private int stat = Integer.MIN_VALUE;
        private int attribute = Integer.MIN_VALUE;
        private String var;
        private Subject subject = Subject.Caster;

        private transient int varKey = -1;

        void link(LinkContext ctx, String name)
        {
            ctx.push("Bind." + name);
            try
            {
                int sources = (statId != null ? 1 : 0) + (attributeId != null ? 1 : 0) + (var != null ? 1 : 0);
                if (sources != 1)
                {
                    ctx.error("binding needs exactly one of \"Stat\", \"Attribute\", \"Var\"");
                    return;
                }
                if (statId != null) stat = ctx.assetIndex(EntityStatType.getAssetMap(), "entity stat", "Stat", statId);
                else if (attributeId != null) attribute = ctx.assetIndex(EntityAttributeType.getAssetMap(), "entity attribute", "Attribute", attributeId);
                else varKey = DataKeys.intern(var);
            }
            finally
            {
                ctx.pop();
            }
        }

        float read(AbilityContext ctx, Ref<EntityStore> target)
        {
            Ref<EntityStore> who = subject.resolve(ctx, target);
            if (stat != Integer.MIN_VALUE)
            {
                EntityStatMap statMap = ctx.commandBuffer.getComponent(who, EntityStatMap.getComponentType());
                if (statMap == null) return 0.0f;

                EntityStatValue value = statMap.get(stat);
                return value != null ? value.get() : 0.0f;
            }
            if (attribute != Integer.MIN_VALUE)
            {
                EntityAttributeMap attributeMap = ctx.commandBuffer.getComponent(who, EntityAttributeMap.getComponentType());
                if (attributeMap == null) return 0.0f;

                EntityAttributeValue value = attributeMap.get(attribute);
                return value != null ? (float) value.getCurrent() : 0.0f;
            }
            if (varKey >= 0)
            {
                AbilityData data = ctx.commandBuffer.getComponent(who, AbilityData.getComponentType());
                return data != null ? (float) data.getNumber(varKey, 0.0) : 0.0f;
            }
            return 0.0f;
        }
    }
}
