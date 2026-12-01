package me.antir.abilityframework.builtin.ability3.core.triggers;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Activates when THIS ability gains a level (driven by {@code AbilityLevelUpEvent}, which
 * fires after the book is already updated — the reacting cast sees the NEW level). Lets an
 * ability rescale its own persistent effects the moment it levels instead of waiting for a
 * recast:
 *
 * <pre>{"Type": "OnLevelUp"}</pre>
 *
 * On a move, the move casts itself; as a top-level trigger, the ability re-activates.
 */
public class OnLevelUpTrigger extends EventTrigger<Void>
{
    public static final BuilderCodec<OnLevelUpTrigger> CODEC =
        BuilderCodec.builder(OnLevelUpTrigger.class, OnLevelUpTrigger::new, Trigger.ABSTRACT_CODEC).build();

    @Override
    public TriggerFamily<Void> family() {
        return TriggerFamily.ON_LEVEL_UP;
    }

    @Override
    public void link(LinkContext ctx) {}
}
