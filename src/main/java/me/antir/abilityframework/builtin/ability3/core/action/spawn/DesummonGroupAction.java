package me.antir.abilityframework.builtin.ability3.core.action.spawn;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.RemoveReason;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.SummonTracker;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/** Removes all of the caster's living constructs in a group (design doc 8.5). */
public class DesummonGroupAction implements Action
{
    public static final BuilderCodec<DesummonGroupAction> CODEC = BuilderCodec.builder(DesummonGroupAction.class, DesummonGroupAction::new)
        .append(new KeyedCodec<>("Group", Codec.STRING, true), (a, v) -> a.group = v, a -> a.group).add()
        .build();

    private String group = "";

    public DesummonGroupAction() {}

    public DesummonGroupAction(String group)
    {
        this.group = group;
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        SummonTracker tracker = ctx.commandBuffer.getComponent(ctx.caster, SummonTracker.getComponentType());
        if (tracker == null) return;
        // Removal is deferred to the command-buffer flush; the tracker self-prunes lazily.
        //
        // tryRemoveEntity, not removeEntity: "desummon this group" inherently means "remove whichever
        // of these are still around", and a group is exactly where a member can already be gone by the
        // time the buffer flushes — a parent in the group taking its OnParentLost children with it kills
        // siblings that are also in the group, and the tracker's entries are pruned lazily so it happily
        // hands back refs for entities that died earlier this tick. The plain call validates at CONSUME
        // time and turns every one of those into an "Invalid entity reference!" on the world thread.
        tracker.forEachInGroup(ctx.store, group, ref -> ctx.commandBuffer.tryRemoveEntity(ref, RemoveReason.REMOVE));
    }
}
