package me.antir.abilityframework.builtin.ability3.core.action.state;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.DataScope;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Sets or clears a boolean {@link AbilityData} flag — presence is the truth value, so no number is
 * stored. A single verb does both: {@code {"Type": "SetFlag", "Flag": "DomainAmplification", "Value": true}}
 * sets it, and the same verb with {@code "Value"} omitted (default {@code false}) clears it, so there is
 * no separate ClearFlag. {@code "Scope"} picks the subject (see {@link DataScope}); the default
 * {@code Auto} writes the gathered targets, else {@code ctx.self}. The boolean counterpart of
 * {@link CaptureValueAction} (its value writer).
 */
public class FlagAction implements Action
{
    public static final BuilderCodec<FlagAction> CODEC = BuilderCodec.builder(FlagAction.class, FlagAction::new)
        .append(new KeyedCodec<>("Flag", Codec.STRING, true), (a, v) -> a.flag = v, a -> a.flag).add()
        .append(new KeyedCodec<>("Value", Codec.BOOLEAN), (a, v) -> a.value = v != null && v, a -> a.value)
        .documentation("True sets the flag; omitted or false clears it (default false).").add()
        .append(new KeyedCodec<>("Scope", DataScope.CODEC), (a, v) -> a.scope = v != null ? v : DataScope.Auto, a -> a.scope).add()
        .build();

    private String flag = "";
    private transient int flagIndex;
    private boolean value;
    private DataScope scope = DataScope.Auto;

    public FlagAction() {}

    /** {@code new FlagAction(true).flag("BlueAttuned")} sets the flag; {@code new FlagAction(false)…} clears it. */
    public FlagAction(boolean value) { this.value = value; }

    public FlagAction flag(String flag) { this.flag = flag != null ? flag : ""; return this; }
    public FlagAction value(boolean value) { this.value = value; return this; }
    public FlagAction scope(DataScope scope) { this.scope = scope; return this; }

    @Override
    public void link(LinkContext ctx)
    {
        if (flag.isEmpty()) ctx.error("missing \"Flag\"");
        else flagIndex = DataKeys.intern(flag);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        switch (scope)
        {
            case Self -> apply(ctx, ctx.self);
            case Caster -> apply(ctx, ctx.caster);
            case Targets -> { for (int i = 0; i < ctx.targetCount; i++) apply(ctx, ctx.targets[i]); }
            case Auto ->
            {
                if (ctx.targetCount == 0) apply(ctx, ctx.self);
                else for (int i = 0; i < ctx.targetCount; i++) apply(ctx, ctx.targets[i]);
            }
        }
    }

    private void apply(AbilityContext ctx, Ref<EntityStore> target)
    {
        if (target == null || !target.isValid()) return;
        if (value)
        {
            ctx.ensureComponent(target, AbilityData.getComponentType()).setFlag(flagIndex);
        }
        else
        {
            AbilityData store = ctx.commandBuffer.getComponent(target, AbilityData.getComponentType());
            if (store != null) store.clearFlag(flagIndex); // nothing to clear if absent
        }
    }
}
