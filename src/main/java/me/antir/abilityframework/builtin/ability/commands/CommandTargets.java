package me.antir.abilityframework.builtin.ability.commands;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nullable;

/** The {@code --target=<player>} plumbing the {@code /ability} subcommands share. */
final class CommandTargets
{
    private CommandTargets() {}

    /** {@code --target}'s player, or the caller; null, after telling the caller, when the target is not in a world. */
    @Nullable
    static Ref<EntityStore> subject(CommandContext context, @Nullable PlayerRef target, Ref<EntityStore> self)
    {
        if (target == null) return self;

        Ref<EntityStore> ref = target.getReference();
        if (ref != null && ref.isValid()) return ref;

        context.sendMessage(Message.raw("That player is not in a world right now."));
        return null;
    }

    static String describe(@Nullable PlayerRef target) {
        return target != null ? target.getUsername() : "you";
    }

    /** The target's world tick: a target in another world runs on another clock. */
    static long tickOf(Ref<EntityStore> ref) {
        return ref.getStore().getExternalData().getWorld().getTick();
    }

    static int tpsOf(Ref<EntityStore> ref) {
        return ref.getStore().getExternalData().getWorld().getTps();
    }
}
