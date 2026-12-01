package me.antir.abilityframework.builtin.ability3.core.unlock.requirement;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import me.antir.abilityframework.builtin.ability3.core.registry.AbilityRegistries;
import me.antir.abilityframework.builtin.ability3.core.unlock.UnlockContext;
import me.antir.abilityframework.builtin.ability3.core.unlock.UnlockRequirement;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/** All nested requirements must be met (AND). The top-level Require/Sustain lists are already AND; use this for nesting under Any/Not. */
public class AllRequirement implements UnlockRequirement
{
    public static final BuilderCodec<AllRequirement> CODEC = BuilderCodec.builder(AllRequirement.class, AllRequirement::new)
        .append(new KeyedCodec<>("Requirements", new ArrayCodec<>(AbilityRegistries.UNLOCK_REQUIREMENTS, UnlockRequirement[]::new), true), (r, v) -> r.requirements = v, r -> r.requirements).add()
        .build();

    private UnlockRequirement[] requirements = UnlockRequirement.EMPTY;

    @Override
    public void link(LinkContext ctx)
    {
        ctx.push("Requirements");
        for (int i = 0; i < requirements.length; i++)
        {
            ctx.push("[" + i + "]");
            requirements[i].link(ctx);
            ctx.pop();
        }
        ctx.pop();
    }

    @Override
    public boolean isMet(UnlockContext ctx)
    {
        for (UnlockRequirement requirement : requirements)
            if (!requirement.isMet(ctx)) return false;
        return true;
    }

    @Override
    public void collectAttributeDependencies(AttributeDependencySink sink)
    {
        for (UnlockRequirement requirement : requirements)
            requirement.collectAttributeDependencies(sink);
    }
}
