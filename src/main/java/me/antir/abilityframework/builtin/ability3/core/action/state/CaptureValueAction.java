package me.antir.abilityframework.builtin.ability3.core.action.state;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.DataScope;
import me.antir.abilityframework.builtin.ability3.core.action.ValueType;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Writes a value into an {@link AbilityData} store — the value WRITER (paired with {@link FetchValueAction},
 * the reader). {@code {"Type": "CaptureValue", "Key": "Heat", "Value": 3}} assigns; supply {@code "Amount"}
 * instead of {@code "Value"} (or set {@code "Op": "Add"}) to accumulate. {@code "Op"} is
 * {@code Set}/{@code Add}/{@code Mul}/{@code Min}/{@code Max}/{@code Remove}; {@code "ValueType"} is
 * {@code Float} (default) or {@code Int}; {@code "Scope"} picks the subject (see {@link DataScope}, default
 * {@code Auto} = the gathered targets, else {@code ctx.self}).
 */
public class CaptureValueAction implements Action
{
    public enum Op { Set, Add, Mul, Min, Max, Remove; static final EnumCodec<Op> CODEC = new EnumCodec<>(Op.class); }

    public static final BuilderCodec<CaptureValueAction> CODEC = BuilderCodec.builder(CaptureValueAction.class, CaptureValueAction::new)
        .append(new KeyedCodec<>("Key", Codec.STRING, true), (a, v) -> a.key = v, a -> a.key).add()
        .append(new KeyedCodec<>("Value", ScaledFloat.CODEC), (a, v) -> { a.value = v; if (a.impliedOp == null) a.impliedOp = Op.Set; }, a -> a.value).add()
        .append(new KeyedCodec<>("Amount", ScaledFloat.CODEC), (a, v) -> { a.value = v; if (a.impliedOp == null) a.impliedOp = Op.Add; }, a -> null)
        .documentation("Alias for Value that defaults Op to Add (accumulate).").add()
        .append(new KeyedCodec<>("Op", Op.CODEC), (a, v) -> a.explicitOp = v, a -> a.op)
        .documentation("Set (default), Add, Mul, Min, Max, or Remove.").add()
        // "ValueType", not "Type": the action map already dispatches on "Type" and feeds the
        // whole document to this codec — an inner "Type" key would re-decode the discriminator.
        .append(new KeyedCodec<>("ValueType", ValueType.CODEC), (a, v) -> a.type = v != null ? v : ValueType.Float, a -> a.type)
        .documentation("Float (default, double axis) or Int (exact-integer axis).").add()
        .append(new KeyedCodec<>("Scope", DataScope.CODEC), (a, v) -> a.scope = v != null ? v : DataScope.Auto, a -> a.scope).add()
        .build();

    private String key = "";
    private transient int keyIndex;
    private ScaledFloat value = ScaledFloat.of(0.0f);
    private Op op = Op.Set;
    private transient Op explicitOp;
    private transient Op impliedOp;
    private ValueType type = ValueType.Float;
    private DataScope scope = DataScope.Auto;

    public CaptureValueAction() {}

    public CaptureValueAction key(String key) { this.key = key != null ? key : ""; return this; }
    public CaptureValueAction value(float value) { this.value = ScaledFloat.of(value); return this; }
    public CaptureValueAction value(ScaledFloat value) { this.value = value; return this; }
    public CaptureValueAction op(Op op) { this.explicitOp = op; return this; }
    public CaptureValueAction type(ValueType type) { this.type = type; return this; }
    public CaptureValueAction scope(DataScope scope) { this.scope = scope; return this; }

    @Override
    public void link(LinkContext ctx)
    {
        if (key.isEmpty()) ctx.error("CaptureValue is missing its \"Key\"");
        else keyIndex = DataKeys.intern(key);
        op = explicitOp != null ? explicitOp : (impliedOp != null ? impliedOp : Op.Set);
        value.resolve(ctx, "Value");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        double amount = ctx.scaled(value);
        switch (scope)
        {
            case Self -> apply(ctx, ctx.self, amount);
            case Caster -> apply(ctx, ctx.caster, amount);
            case Targets -> { for (int i = 0; i < ctx.targetCount; i++) apply(ctx, ctx.targets[i], amount); }
            case Auto ->
            {
                if (ctx.targetCount == 0) apply(ctx, ctx.self, amount);
                else for (int i = 0; i < ctx.targetCount; i++) apply(ctx, ctx.targets[i], amount);
            }
        }
    }

    private void apply(AbilityContext ctx, Ref<EntityStore> target, double amount)
    {
        if (target == null || !target.isValid()) return;
        AbilityData store = ctx.ensureComponent(target, AbilityData.getComponentType());
        if (type == ValueType.Int) applyInt(store, (long) amount);
        else applyNumber(store, amount);
    }

    private void applyNumber(AbilityData store, double amount)
    {
        switch (op)
        {
            case Set -> store.setNumber(keyIndex, amount);
            case Add -> store.addNumber(keyIndex, amount);
            case Mul -> store.setNumber(keyIndex, store.getNumber(keyIndex, 0.0) * amount);
            case Min -> store.setNumber(keyIndex, Math.min(store.getNumber(keyIndex, amount), amount));
            case Max -> store.setNumber(keyIndex, Math.max(store.getNumber(keyIndex, amount), amount));
            case Remove -> store.removeNumber(keyIndex);
        }
    }

    private void applyInt(AbilityData store, long amount)
    {
        switch (op)
        {
            case Set -> store.setInt(keyIndex, amount);
            case Add -> store.addInt(keyIndex, amount);
            case Mul -> store.setInt(keyIndex, store.getInt(keyIndex, 0L) * amount);
            case Min -> store.setInt(keyIndex, Math.min(store.getInt(keyIndex, amount), amount));
            case Max -> store.setInt(keyIndex, Math.max(store.getInt(keyIndex, amount), amount));
            case Remove -> store.removeInt(keyIndex);
        }
    }
}
