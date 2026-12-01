package me.antir.abilityframework.builtin.ability3.core.unlock.requirement;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.core.unlock.UnlockContext;
import me.antir.abilityframework.builtin.ability3.core.unlock.UnlockRequirement;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Met when a value/flag in the entity's {@link AbilityData} satisfies the bounds:
 * {"Type": "Data", "Key": "ChapterCleared", "AtLeast": 1}. "Present": true/false gates on the
 * key merely existing (the SetFlag boolean convention). Use this for quest/progress flags set
 * by other abilities or systems without minting a dedicated stat.
 */
public class DataRequirement implements UnlockRequirement
{
    public static final BuilderCodec<DataRequirement> CODEC = BuilderCodec.builder(DataRequirement.class, DataRequirement::new)
        .append(new KeyedCodec<>("Key", Codec.STRING, true), (r, v) -> r.key = v, r -> r.key).add()
        .append(new KeyedCodec<>("AtLeast", Codec.DOUBLE), (r, v) -> r.atLeast = v, r -> r.atLeast).add()
        .append(new KeyedCodec<>("Below", Codec.DOUBLE), (r, v) -> r.below = v, r -> r.below).add()
        .append(new KeyedCodec<>("Present", Codec.BOOLEAN), (r, v) -> r.present = v, r -> r.present).add()
        .build();

    private String key;
    private int keyIndex = -1;
    private Double atLeast;
    private Double below;
    private Boolean present;

    @Override
    public void link(LinkContext ctx)
    {
        if (key == null || key.isEmpty()) ctx.error("Data requirement is missing its \"Key\"");
        if (atLeast == null && below == null && present == null)
            ctx.error("Data requirement needs \"AtLeast\", \"Below\" and/or \"Present\"");
        if (key != null && !key.isEmpty()) keyIndex = DataKeys.intern(key);
    }

    @Override
    public boolean isMet(UnlockContext ctx)
    {
        if (present != null && AbilityData.isActive(ctx.reader(), ctx.entity, keyIndex) != present) return false;
        if (atLeast == null && below == null) return true;
        double value = AbilityData.read(ctx.reader(), ctx.entity, keyIndex, 0.0);
        if (atLeast != null && value < atLeast) return false;
        return below == null || value < below;
    }

    @Override
    public void collectAttributeDependencies(AttributeDependencySink sink) {
        sink.none(); // reads no entity attributes
    }
}