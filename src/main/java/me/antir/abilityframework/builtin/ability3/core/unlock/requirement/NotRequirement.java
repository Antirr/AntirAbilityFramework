package me.antir.abilityframework.builtin.ability3.core.unlock.requirement;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.core.registry.AbilityRegistries;
import me.antir.abilityframework.builtin.ability3.core.unlock.UnlockContext;
import me.antir.abilityframework.builtin.ability3.core.unlock.UnlockRequirement;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/** Inverts a single nested requirement (NOT): {"Type": "Not", "Requirement": { ... }}. */
public class NotRequirement implements UnlockRequirement
{
    public static final BuilderCodec<NotRequirement> CODEC = BuilderCodec.builder(NotRequirement.class, NotRequirement::new)
        .append(new KeyedCodec<>("Requirement", AbilityRegistries.UNLOCK_REQUIREMENTS, true), (r, v) -> r.inner = v, r -> r.inner).add()
        .build();

    private UnlockRequirement inner;

    @Override
    public void link(LinkContext ctx)
    {
        if (inner == null) ctx.error("Not requirement is missing its \"Requirement\"");
        else
        {
            ctx.push("Requirement");
            inner.link(ctx);
            ctx.pop();
        }
    }

    @Override
    public boolean isMet(UnlockContext ctx)
    {
        return inner == null || !inner.isMet(ctx);
    }

    @Override
    public void collectAttributeDependencies(AttributeDependencySink sink)
    {
        if (inner != null) inner.collectAttributeDependencies(sink);
        else sink.none();
    }
}
