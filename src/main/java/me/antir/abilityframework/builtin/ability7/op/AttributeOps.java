package me.antir.abilityframework.builtin.ability7.op;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.Formula;
import me.antir.abilityframework.builtin.ability7.runtime.Op;
import me.antir.abilityframework.builtin.attributes.api.AttributeService;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeType;
import me.antir.abilityframework.builtin.attributes.data.clamp.RangeBound;

import java.util.Locale;

/**
 * {@code ModifyAttribute}: each target's attribute (the Attributes sub-plugin), written at the flush.
 *
 * <pre>
 * { "ModifyAttribute": { "Attribute": "MeleeDamage", "Mode": "Mult", "Amount": "0.30 + 0.03 * (Level - 1)", "Key": "blue_fists" } }
 * { "ModifyAttribute": { "Attribute": "MeleeDamage", "Key": "blue_fists", "Remove": true } }
 * </pre>
 *
 * {@code Mode}: {@code Add}/{@code Set} write the base; {@code Mult} (the bonus, applied as 1 + Amount),
 * {@code AddMod} and {@code Override} put a modifier under {@code Key} (default {@code #<ability id>}), which
 * {@code Remove} lifts; {@code Capacity} sets the upper bound. A keyed modifier never bakes into the base, so
 * a teardown that is skipped cannot leave a permanent buff behind.
 */
public final class AttributeOps
{
    private AttributeOps() {}

    private enum Mode { ADD, SET, MULT, ADD_MOD, OVERRIDE, CAPACITY }

    /**
     * {@code { "AddResource": { "Id": "FlameKindling", "Amount": 3 } }}: adds to (negative: takes from) each target's host
     * resource ({@code AbilityExtensions.resource}), clamped by the host. Written as the op runs, so a later read in
     * the same hook sees it.
     */
    public static final class ResourceSpec implements OpSpec
    {
        public static final BuilderCodec<ResourceSpec> CODEC = BuilderCodec.builder(ResourceSpec.class, ResourceSpec::new)
            .append(new KeyedCodec<>("Id", Codec.STRING), (s, v) -> s.id = v, s -> s.id).add()
            .append(new KeyedCodec<>("Amount", Formula.CODEC), (s, v) -> s.amount = v, s -> s.amount).add()
            .build();

        String id;
        Formula amount;

        @Override
        public Op link(Linker l)
        {
            int index = id != null ? me.antir.abilityframework.builtin.ability7.Ability7.extensions().resourceIndex(l.text(id)) : -1;
            if (index < 0)
            {
                l.error("'" + id + "' is not a registered resource");
                return ctx -> true;
            }
            var resource = me.antir.abilityframework.builtin.ability7.Ability7.extensions().resource(index);
            Expr a = l.expr(amount, Expr.ZERO);
            return (TargetOps.PerTarget) (ctx, t) ->
            {
                float v = a.eval(ctx);
                if (v != 0f) resource.add(ctx.access, t, v);
            };
        }
    }

    public static final class ModifySpec implements OpSpec
    {
        public static final BuilderCodec<ModifySpec> CODEC = BuilderCodec.builder(ModifySpec.class, ModifySpec::new)
            .append(new KeyedCodec<>("Attribute", Codec.STRING), (s, v) -> s.attribute = v, s -> s.attribute).add()
            .append(new KeyedCodec<>("Mode", Codec.STRING), (s, v) -> s.mode = v, s -> s.mode).add()
            .append(new KeyedCodec<>("Amount", Formula.CODEC), (s, v) -> s.amount = v, s -> s.amount).add()
            .append(new KeyedCodec<>("Key", Codec.STRING), (s, v) -> s.key = v, s -> s.key).add()
            .append(new KeyedCodec<>("Remove", Codec.BOOLEAN), (s, v) -> s.remove = v, s -> s.remove).add()
            .build();

        String attribute, mode, key;
        Formula amount;
        boolean remove;

        @Override
        public Op link(Linker l)
        {
            if (EntityAttributeType.getAssetStore() == null)
            {
                l.error("the Attributes sub-plugin is not loaded, so '" + attribute + "' cannot be modified");
                return ctx -> true;
            }
            int type = attribute != null ? EntityAttributeType.getIndex(l.text(attribute)) : -1;
            if (type < 0)
            {
                l.error("'" + attribute + "' is not an attribute");
                return ctx -> true;
            }
            Mode m = switch (mode == null ? "ADD" : mode.toUpperCase(Locale.ROOT))
            {
                case "ADD" -> Mode.ADD;
                case "SET" -> Mode.SET;
                case "MULT" -> Mode.MULT;
                case "ADDMOD" -> Mode.ADD_MOD;
                case "OVERRIDE" -> Mode.OVERRIDE;
                case "CAPACITY" -> Mode.CAPACITY;
                default -> null;
            };
            if (m == null)
            {
                l.error("Mode is Add, Set, Mult, AddMod, Override or Capacity");
                return ctx -> true;
            }
            boolean keyed = m == Mode.MULT || m == Mode.ADD_MOD || m == Mode.OVERRIDE;
            if (remove && !keyed && mode != null) l.error("Remove lifts a keyed modifier (Mult, AddMod, Override)");
            if (!remove && amount == null) l.error("ModifyAttribute needs an Amount (or Remove: true)");
            Expr value = l.expr(amount, Expr.ZERO);
            String fixedKey = key != null ? l.text(key) : null;
            boolean lift = remove;
            return (TargetOps.PerTarget) (ctx, t) ->
            {
                String k = fixedKey != null ? fixedKey : "#" + (ctx.ability != null ? ctx.ability.id : "ability7");
                double v = lift ? 0.0 : value.eval(ctx);
                ctx.sinks().later(store ->
                {
                    if (!t.isValid()) return;
                    if (lift)
                    {
                        AttributeService.removeModifier(t, store, type, k);
                        return;
                    }
                    switch (m)
                    {
                        case ADD -> AttributeService.adjustBase(t, store, type, v);
                        case SET -> AttributeService.setBase(t, store, type, v);
                        case MULT -> AttributeService.putMultiplicativeModifier(t, store, type, k, v);
                        case ADD_MOD -> AttributeService.putAdditiveModifier(t, store, type, k, v);
                        case OVERRIDE -> AttributeService.putOverrideModifier(t, store, type, k, v);
                        case CAPACITY ->
                        {
                            RangeBound bound = AttributeService.getBound(t, store, type, RangeBound.class);
                            AttributeService.setBound(t, store, type, new RangeBound(bound != null ? bound.getMin() : 0.0, v));
                        }
                    }
                });
            };
        }
    }
}
