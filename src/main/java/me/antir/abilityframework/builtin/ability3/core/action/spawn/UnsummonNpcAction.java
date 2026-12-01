package me.antir.abilityframework.builtin.ability3.core.action.spawn;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.SummonTracker;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

import java.util.ArrayList;
import java.util.List;

/**
 * Recalls (despawns) the caster's living summons of a {@code Group}, the partner to
 * {@link SummonNpcAction}. Cleans the owner's {@link SummonTracker} and gives the player a recall
 * message, unlike the bare {@link DesummonGroupAction} (which just removes constructs without
 * feedback). {@link SummonNpcAction}'s {@code Toggle} delegates to {@link #recall} so a single
 * summon ability summons on first cast and unsummons on the next.
 *
 * <pre>{ "Type": "UnsummonNpc", "Group": "summon_wolf" }</pre>
 */
public class UnsummonNpcAction implements Action
{
    public static final BuilderCodec<UnsummonNpcAction> CODEC = BuilderCodec.builder(UnsummonNpcAction.class, UnsummonNpcAction::new)
        .append(new KeyedCodec<>("Group", Codec.STRING, true), (a, v) -> a.group = v, a -> a.group)
        .documentation("The summon Group to recall (matches the SummonNpc Group).").add()
        .build();

    private String group = "";

    public UnsummonNpcAction() {}

    public UnsummonNpcAction(String group)
    {
        this.group = group;
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        recall(ctx, group);
    }

    /** Recalls the caster's living summons of {@code group}; returns true if any were removed. */
    public static boolean recall(AbilityContext ctx, String group)
    {
        SummonTracker tracker = ctx.commandBuffer.getComponent(ctx.caster, SummonTracker.getComponentType());
        if (tracker == null) return false;

        List<Ref<EntityStore>> alive = new ArrayList<>();
        tracker.forEachInGroup(ctx.store, group, alive::add);
        if (alive.isEmpty()) return false;

        for (Ref<EntityStore> summon : alive)
        {
            UUIDComponent uuid = ctx.commandBuffer.getComponent(summon, UUIDComponent.getComponentType());
            if (uuid != null) tracker.remove(uuid.getUuid());
            ctx.commandBuffer.removeEntity(summon, RemoveReason.REMOVE);
        }
        PlayerRef player = ctx.commandBuffer.getComponent(ctx.caster, PlayerRef.getComponentType());
        if (player != null) player.sendMessage(Message.raw("Unsummoned."));
        return true;
    }
}
