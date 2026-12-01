package me.antir.abilityframework.builtin.ability3.command;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.arguments.system.DefaultArg;
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractCommandCollection;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityModifiers;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityDefinitions;
import me.antir.abilityframework.builtin.ability3.data.asset.ModifierAsset;
import me.antir.abilityframework.builtin.ability3.socket.AbilitySockets;
import me.antir.abilityframework.builtin.ability3.socket.SocketableAbilityAsset;

/**
 * /aaf mod learn|unlearn|slot|unslot|swap|list — the modifier-socket command surface.
 * Thin shell over {@link AbilitySockets}: ownership pool in AbilityData flags, sockets as
 * ability-scoped book grants, capacity from {@link SocketableAbilityAsset}.
 */
public class ModCommand extends AbstractCommandCollection
{
    public ModCommand()
    {
        super("mod", "Learn and socket ability modifiers at runtime");
        this.addSubCommand(new LearnCommand());
        this.addSubCommand(new UnlearnCommand());
        this.addSubCommand(new SlotSubCommand());
        this.addSubCommand(new UnslotCommand());
        this.addSubCommand(new SwapCommand());
        this.addSubCommand(new ListCommand());
    }

    static SuggestArgType modifierIds(String argName)
    {
        return new SuggestArgType(argName, "<modifier-id>", () -> {
            var map = ModifierAsset.getAssetMap();
            return map != null ? map.getAssetMap().keySet() : java.util.List.of();
        });
    }

    static SuggestArgType abilityIds()
    {
        return new SuggestArgType("ability", "<ability-id>", AbilityDefinitions::ids);
    }

    /** The modifier asset, or null with player feedback. */
    static ModifierAsset resolveModifier(CommandContext context, String modifierId)
    {
        ModifierAsset modifier = ModifierAsset.getAssetMap() != null
            ? ModifierAsset.getAssetMap().getAsset(modifierId) : null;
        if (modifier == null) context.sendMessage(Message.raw("Unknown modifier '" + modifierId + "'"));
        return modifier;
    }

    /** Learned-ability check shared by the socket verbs; feedback on failure. */
    static boolean requireLearned(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, String abilityId)
    {
        if (AbilityBooks.knows(store, ref, abilityId)) return true;
        context.sendMessage(Message.raw("Not learned: " + abilityId + " — /aaf learn it first"));
        return false;
    }

    static String socketLine(AbilityModifiers ledger, String abilityId)
    {
        String[] socketed = AbilitySockets.socketedFor(ledger, abilityId);
        return abilityId + " [" + String.join(", ", socketed) + "] ("
            + socketed.length + "/" + AbilitySockets.capacity(abilityId) + ")";
    }

    public static class LearnCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<String> modifierArg = this.withRequiredArg("modifier", "Modifier id, or \"all\"", ArgTypes.STRING)
            .withSuggestionOverride(modifierIds("modifier"));

        public LearnCommand()
        {
            super("learn", "Add a modifier (or \"all\") to your owned pool");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            AbilityData data = store.ensureAndGetComponent(ref, AbilityData.getComponentType());
            String modifierId = modifierArg.get(context);
            if ("all".equalsIgnoreCase(modifierId))
            {
                var map = ModifierAsset.getAssetMap();
                int learned = 0;
                if (map != null)
                    for (String id : map.getAssetMap().keySet())
                        if (AbilitySockets.learn(data, id)) learned++;
                context.sendMessage(Message.raw("Learned " + learned + " modifiers into the pool"));
                return;
            }
            if (resolveModifier(context, modifierId) == null) return;
            context.sendMessage(Message.raw(AbilitySockets.learn(data, modifierId)
                ? "Learned modifier " + modifierId + " — /aaf mod slot <ability> " + modifierId
                : "Already owned: " + modifierId));
        }
    }

    public static class UnlearnCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<String> modifierArg = this.withRequiredArg("modifier", "Modifier id", ArgTypes.STRING)
            .withSuggestionOverride(modifierIds("modifier"));

        public UnlearnCommand()
        {
            super("unlearn", "Remove a modifier from your pool (unsockets it everywhere)");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            AbilityData data = store.getComponent(ref, AbilityData.getComponentType());
            AbilityModifiers ledger = AbilityBooks.modifiers(store, ref);
            String modifierId = modifierArg.get(context);
            context.sendMessage(Message.raw(AbilitySockets.unlearn(data, ledger, modifierId)
                ? "Unlearned modifier " + modifierId
                : "Not owned: " + modifierId));
        }
    }

    public static class SlotSubCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<String> abilityArg = this.withRequiredArg("ability", "Ability id", ArgTypes.STRING)
            .withSuggestionOverride(abilityIds());
        private final RequiredArg<String> modifierArg = this.withRequiredArg("modifier", "Modifier id", ArgTypes.STRING)
            .withSuggestionOverride(modifierIds("modifier"));

        public SlotSubCommand()
        {
            super("slot", "Socket an owned modifier into a learned Socketable ability");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            String abilityId = abilityArg.get(context);
            String modifierId = modifierArg.get(context);
            AbilityModifiers ledger = AbilityBooks.modifiers(store, ref);
            AbilityData data = store.getComponent(ref, AbilityData.getComponentType());
            if (!requireLearned(context, store, ref, abilityId)) return;
            if (resolveModifier(context, modifierId) == null) return;
            switch (AbilitySockets.slot(ledger, data, abilityId, modifierId))
            {
                case OK -> context.sendMessage(Message.raw(socketLine(ledger, abilityId)));
                case NOT_OWNED -> context.sendMessage(Message.raw("Not owned: " + modifierId + " — /aaf mod learn it first"));
                case NOT_SOCKETABLE -> context.sendMessage(Message.raw(abilityId + " is not socketable (needs a SocketableAbility asset with \"Sockets\")"));
                case ALREADY_SOCKETED -> context.sendMessage(Message.raw(abilityId + " already holds " + modifierId));
                case FULL -> context.sendMessage(Message.raw(abilityId + " sockets are full — /aaf mod unslot or swap first: "
                    + String.join(", ", AbilitySockets.socketedFor(ledger, abilityId))));
                default -> context.sendMessage(Message.raw("Couldn't socket " + modifierId + " into " + abilityId));
            }
        }
    }

    public static class UnslotCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<String> abilityArg = this.withRequiredArg("ability", "Ability id", ArgTypes.STRING)
            .withSuggestionOverride(abilityIds());
        private final RequiredArg<String> modifierArg = this.withRequiredArg("modifier", "Modifier id", ArgTypes.STRING)
            .withSuggestionOverride(modifierIds("modifier"));

        public UnslotCommand()
        {
            super("unslot", "Remove a socketed modifier from an ability (back to the pool)");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            String abilityId = abilityArg.get(context);
            String modifierId = modifierArg.get(context);
            AbilityModifiers ledger = AbilityBooks.modifiers(store, ref);
            if (AbilitySockets.unslot(ledger, abilityId, modifierId) != AbilitySockets.Result.OK)
            {
                context.sendMessage(Message.raw(modifierId + " is not socketed in " + abilityId));
                return;
            }
            context.sendMessage(Message.raw(socketLine(ledger, abilityId)));
        }
    }

    public static class SwapCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<String> abilityArg = this.withRequiredArg("ability", "Ability id", ArgTypes.STRING)
            .withSuggestionOverride(abilityIds());
        private final RequiredArg<String> outArg = this.withRequiredArg("out", "Socketed modifier to remove", ArgTypes.STRING)
            .withSuggestionOverride(modifierIds("out"));
        private final RequiredArg<String> inArg = this.withRequiredArg("in", "Owned modifier to socket instead", ArgTypes.STRING)
            .withSuggestionOverride(modifierIds("in"));

        public SwapCommand()
        {
            super("swap", "Replace one socketed modifier with another owned one");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            String abilityId = abilityArg.get(context);
            String out = outArg.get(context);
            String in = inArg.get(context);
            AbilityModifiers ledger = AbilityBooks.modifiers(store, ref);
            AbilityData data = store.getComponent(ref, AbilityData.getComponentType());
            if (!requireLearned(context, store, ref, abilityId)) return;
            if (resolveModifier(context, in) == null) return;
            switch (AbilitySockets.swap(ledger, data, abilityId, out, in))
            {
                case OK -> context.sendMessage(Message.raw(socketLine(ledger, abilityId) + " (swapped " + out + " -> " + in + ")"));
                case NOT_SOCKETED -> context.sendMessage(Message.raw(out + " is not socketed in " + abilityId));
                case NOT_OWNED -> context.sendMessage(Message.raw("Not owned: " + in + " — /aaf mod learn it first"));
                case ALREADY_SOCKETED -> context.sendMessage(Message.raw(abilityId + " already holds " + in));
                default -> context.sendMessage(Message.raw("Couldn't swap " + out + " for " + in + " in " + abilityId));
            }
        }
    }

    public static class ListCommand extends AbstractPlayerCommand
    {
        private final DefaultArg<String> abilityArg = this.withDefaultArg("ability",
            "Ability to detail; omit for pool + all sockets", ArgTypes.STRING, "", "all");

        public ListCommand()
        {
            super("list", "Show your modifier pool and sockets (/aaf mod list [ability])");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            AbilityModifiers ledger = AbilityBooks.modifiers(store, ref);
            AbilityData data = store.getComponent(ref, AbilityData.getComponentType());
            String abilityId = abilityArg.get(context);
            if (abilityId != null && !abilityId.isEmpty())
            {
                if (!requireLearned(context, store, ref, abilityId)) return;
                context.sendMessage(Message.raw(socketLine(ledger, abilityId)
                    + (AbilitySockets.capacity(abilityId) <= 0 ? " — not socketable" : "")));
                return;
            }
            var pool = AbilitySockets.owned(data);
            context.sendMessage(Message.raw("Pool (" + pool.size() + "): " + String.join(", ", pool)));

            int count = AbilityBooks.slotCount(store, ref);
            for (int slot = 0; slot < count; slot++)
            {
                String id = AbilityBooks.abilityId(store, ref, slot);
                if (AbilitySockets.capacity(id) > 0 || AbilitySockets.socketedFor(ledger, id).length > 0)
                    context.sendMessage(Message.raw("  " + socketLine(ledger, id)));
            }
        }
    }
}
