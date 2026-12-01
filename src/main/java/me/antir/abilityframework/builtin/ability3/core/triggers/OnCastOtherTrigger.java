package me.antir.abilityframework.builtin.ability3.core.triggers;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.data.Tags;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;

/**
 * Activates the ability when the owner casts a DIFFERENT ability through a manual/held
 * door (trigger-originated casts never chain). Optional tag filter:
 * {"Type": "OnCastOther", "WithTag": "Fire"}.
 */
public class OnCastOtherTrigger extends EventTrigger<AbilityProgram>
{
    public static final BuilderCodec<OnCastOtherTrigger> CODEC = BuilderCodec.builder(OnCastOtherTrigger.class, OnCastOtherTrigger::new, Trigger.ABSTRACT_CODEC)
        .append(new KeyedCodec<>("WithTag", Codec.STRING), (t, v) -> t.withTag = v, t -> t.withTag).add()
        .build();

    private String withTag;
    private transient int tagIndex = -1;

    @Override
    public TriggerFamily<AbilityProgram> family() {
        return TriggerFamily.ON_CAST_OTHER;
    }

    @Override
    public void link(LinkContext ctx)
    {
        tagIndex = withTag != null && !withTag.isEmpty() ? Tags.intern(withTag) : -1;
    }

    @Override
    public boolean matches(int level, AbilityProgram castProgram)
    {
        if (tagIndex < 0) return true;
        return castProgram.tagSet.contains(tagIndex);
    }
}
