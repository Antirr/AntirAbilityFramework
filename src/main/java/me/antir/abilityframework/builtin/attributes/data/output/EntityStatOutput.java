package me.antir.abilityframework.builtin.attributes.data.output;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatValue;
import com.hypixel.hytale.server.core.modules.entitystats.asset.EntityStatType;
import com.hypixel.hytale.server.core.modules.entitystats.modifier.Modifier;
import com.hypixel.hytale.server.core.modules.entitystats.modifier.StaticModifier;

import javax.annotation.Nonnull;

/**
 * When the source attribute changes, applies a scaled modifier to a Hytale {@link EntityStatValue}.
 *
 * <p>Saves the current value before modifying, then restores it according to
 * {@link PostApplyBehavior} — mirroring the approach in {@code StatModifierEffect}.
 */
public class EntityStatOutput implements IAttributeOutput
{
    /**
     * Controls what happens to the stat's current value after the max modifier changes.
     */
    public enum PostApplyBehavior
    {
        /** Current value is preserved (clamped down to new max if it exceeded it). */
        NONE,
        /** Current value is always set to the new max. */
        FILL,
        /** Current is set to new max only if it was already at max before the change. */
        SMART_FILL
    }

    public static final BuilderCodec<EntityStatOutput> CODEC = BuilderCodec
            .builder(EntityStatOutput.class, EntityStatOutput::new)
            .append(new KeyedCodec<>("Stat", Codec.STRING),
                    (o, v) -> o.stat = v != null ? v : "", o -> o.stat).add()
            .append(new KeyedCodec<>("Scale", Codec.DOUBLE),
                    (o, v) -> o.scale = v != null ? v : 1.0, o -> o.scale).add()
            .append(new KeyedCodec<>("CalculationType", new EnumCodec<>(StaticModifier.CalculationType.class)),
                    (o, v) -> o.calculationType = v != null ? v : StaticModifier.CalculationType.ADDITIVE,
                    o -> o.calculationType).add()
            .append(new KeyedCodec<>("Target", new EnumCodec<>(Modifier.ModifierTarget.class, EnumCodec.EnumStyle.CAMEL_CASE)),
                    (o, v) -> o.modifierTarget = v != null ? v : Modifier.ModifierTarget.MAX,
                    o -> o.modifierTarget).add()
            .append(new KeyedCodec<>("PostApply", new EnumCodec<>(PostApplyBehavior.class, EnumCodec.EnumStyle.CAMEL_CASE)),
                    (o, v) -> o.postApply = v != null ? v : PostApplyBehavior.SMART_FILL,
                    o -> o.postApply).add()
            .build();

    private String stat = "";
    private double scale = 1.0;
    private StaticModifier.CalculationType calculationType = StaticModifier.CalculationType.ADDITIVE;
    private Modifier.ModifierTarget modifierTarget = Modifier.ModifierTarget.MAX;
    private PostApplyBehavior postApply = PostApplyBehavior.SMART_FILL;

    @Override
    public void apply(@Nonnull AttributeOutputContext ctx)
    {
        EntityStatMap statMap = ctx.store.getComponent(ctx.ref, EntityStatMap.getComponentType());
        if (statMap == null || stat.isEmpty()) return;

        int statIndex = EntityStatType.getAssetMap().getIndexOrDefault(stat, Integer.MIN_VALUE);
        if (statIndex == Integer.MIN_VALUE) return;

        EntityStatValue before = statMap.get(statIndex);
        float savedCurrent = before != null ? (float) before.get() : 0f;
        float savedMax     = before != null ? (float) before.getMax() : 0f;

        statMap.putModifier(statIndex, ctx.outputKey(),
                new StaticModifier(modifierTarget, calculationType, (float) (ctx.newValue * scale)));
        statMap.update();

        EntityStatValue after  = statMap.get(statIndex);
        float newMax = after != null ? (float) after.getMax() : 0f;

        float targetCurrent;
        if (postApply == PostApplyBehavior.FILL)
        {
            targetCurrent = newMax;
        }
        else if (postApply == PostApplyBehavior.SMART_FILL)
        {
            targetCurrent = savedCurrent >= savedMax ? newMax : Math.min(savedCurrent, newMax);
        }
        else
        {
            targetCurrent = Math.min(savedCurrent, newMax);
        }
        statMap.setStatValue(statIndex, targetCurrent);
    }

    @Override
    public void remove(@Nonnull AttributeOutputContext ctx)
    {
        EntityStatMap statMap = ctx.store.getComponent(ctx.ref, EntityStatMap.getComponentType());
        if (statMap == null || stat.isEmpty()) return;

        int statIndex = EntityStatType.getAssetMap().getIndexOrDefault(stat, Integer.MIN_VALUE);
        if (statIndex == Integer.MIN_VALUE) return;

        EntityStatValue before = statMap.get(statIndex);
        float savedCurrent = before != null ? (float) before.get() : 0f;

        statMap.removeModifier(statIndex, ctx.outputKey());
        statMap.update();

        EntityStatValue after = statMap.get(statIndex);
        float newMax = after != null ? (float) after.getMax() : 0f;
        statMap.setStatValue(statIndex, Math.min(savedCurrent, newMax));
    }
}
