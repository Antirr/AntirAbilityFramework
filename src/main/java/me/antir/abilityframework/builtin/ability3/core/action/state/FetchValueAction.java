package me.antir.abilityframework.builtin.ability3.core.action.state;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.DataScope;
import me.antir.abilityframework.builtin.ability3.core.action.ValueType;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.FailReason;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Reads a value from an {@link AbilityData} store and fails the cast when it falls outside the bounds —
 * the value READER (paired with {@link CaptureValueAction}). Not a "guard": a plain action that sets
 * {@code ctx.result = FAILED}, which halts the flat program.
 * {@code {"Type": "FetchValue", "Key": "RctTask", "AtLeast": 1, "Below": 2}}. {@code Below} is the
 * exclusive upper bound (mirrors Stat). {@code "ValueType"} Float (default) / Int; {@code "Subject"} picks
 * whose store to read (default {@code ctx.self}; {@code Targets} = the first gathered target).
 */
public class FetchValueAction implements Action
{
    public static final BuilderCodec<FetchValueAction> CODEC = BuilderCodec.builder(FetchValueAction.class, FetchValueAction::new)
        .append(new KeyedCodec<>("Key", Codec.STRING, true), (a, v) -> a.key = v, a -> a.key).add()
        .append(new KeyedCodec<>("AtLeast", ScaledFloat.CODEC), (a, v) -> a.atLeast = v, a -> a.atLeast).add()
        .append(new KeyedCodec<>("Below", ScaledFloat.CODEC), (a, v) -> a.below = v, a -> a.below)
        .documentation("Exclusive upper bound: value must be strictly less than this.").add()
        .append(new KeyedCodec<>("AtMost", ScaledFloat.CODEC), (a, v) -> a.atMost = v, a -> a.atMost).add()
        .append(new KeyedCodec<>("Default", ScaledFloat.CODEC), (a, v) -> a.fallback = v != null ? v : ScaledFloat.of(0), a -> a.fallback).add()
        // "ValueType", not "Type": see CaptureValueAction — an inner "Type" key collides with
        // the action-map discriminator.
        .append(new KeyedCodec<>("ValueType", ValueType.CODEC), (a, v) -> a.type = v != null ? v : ValueType.Float, a -> a.type).add()
        .append(new KeyedCodec<>("Subject", DataScope.CODEC), (a, v) -> a.subject = v != null ? v : DataScope.Self, a -> a.subject).add()
        .build();

    private String key = "";
    private transient int keyIndex;
    private ScaledFloat atLeast;
    private ScaledFloat below;
    private ScaledFloat atMost;
    private ScaledFloat fallback = ScaledFloat.of(0);
    private ValueType type = ValueType.Float;
    private DataScope subject = DataScope.Self;

    @Override
    public boolean sideEffectFree() {
        return true;
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (key.isEmpty()) ctx.error("FetchValue is missing its \"Key\"");
        else keyIndex = DataKeys.intern(key);
        if (atLeast != null) atLeast.resolve(ctx, "AtLeast");
        if (below != null) below.resolve(ctx, "Below");
        if (atMost != null) atMost.resolve(ctx, "AtMost");
        fallback.resolve(ctx, "Default");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        Ref<EntityStore> ref = subject.resolveSubject(ctx);
        AbilityData store = ref != null && ref.isValid()
            ? ctx.commandBuffer.getComponent(ref, AbilityData.getComponentType()) : null;
        double fallback = this.fallback.value(ctx);
        double value = store == null ? fallback
            : type == ValueType.Int ? store.getInt(keyIndex, (long) fallback) : store.getNumber(keyIndex, fallback);
        if ((atLeast != null && value < ctx.scaled(atLeast))
            || (below != null && value >= ctx.scaled(below))
            || (atMost != null && value > ctx.scaled(atMost)))
            ctx.fail(FailReason.MISSING_VALUE, "FetchValue");
    }
}
