package me.antir.abilityframework.builtin.archetype.commands;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractCommandCollection;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.api.AbilityApi;
import me.antir.abilityframework.builtin.archetype.api.ArchetypeService;
import me.antir.abilityframework.builtin.archetype.api.ArchetypeSignals;
import me.antir.abilityframework.builtin.archetype.data.IArchetype;
import me.antir.abilityframework.builtin.archetype.component.ArchetypeComponent;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/**
 * /archetype add|remove|grantxp|removexp &lt;archetypeId&gt; [amount]
 * <p>
 * Debug/admin commands for managing archetypes (classes / races / innate techniques) on the player:
 * add or remove an archetype, and grant or remove archetype XP. Every change re-evaluates the
 * gen-4 unlock layer for the subject — see {@link #reevaluateUnlocks}.
 */
public class ArchetypeCommands extends AbstractCommandCollection
{
    public ArchetypeCommands()
    {
        super("archetype", "Archetype management commands");
        this.addSubCommand(new AddArchetypeCommand());
        this.addSubCommand(new RemoveArchetypeCommand());
        this.addSubCommand(new GrantArchetypeXpCommand());
        this.addSubCommand(new RemoveArchetypeXpCommand());
    }

    // ── helpers ────────────────────────────────────────────────────────────────
    @Nullable
    private static IArchetype resolve(@Nonnull String id, @Nonnull PlayerRef playerRef)
    {
        IArchetype archetype = ArchetypeService.get(id);
        if (archetype == null)
        {
            // Partial, case-insensitive match fallback.
            for (IArchetype a : ArchetypeService.all())
            {
                if (a.getId().toLowerCase().contains(id.toLowerCase())) { archetype = a; break; }
            }
        }
        if (archetype == null)
        {
            playerRef.sendMessage(Message.raw("Archetype not found: " + id).color(Color.RED));
            List<String> ids = new ArrayList<>();
            for (IArchetype a : ArchetypeService.all()) ids.add(a.getId());
            playerRef.sendMessage(Message.raw("Available: " + String.join(", ", ids)).color(Color.GRAY));
        }
        return archetype;
    }

    /**
     * Re-evaluates unlock gates after this command has written the entity's archetypes by hand.
     *
     * <p>Both halves are needed and neither subsumes the other. The signal is what a gate watching
     * {@code Archetype:<id>} is woken by, and it is the only thing that can open an {@code "Auto"}
     * gate — one nobody has claimed. {@link AbilityApi#settleUnlocks} re-tests everything the entity
     * is already WAITING on, which catches a claim whose gate reads some other requirement that has
     * quietly become satisfiable. A command that edits the component directly, rather than going
     * through {@code grant}/{@code revoke}, is exactly the case the settle door exists for.
     */
    private static void reevaluateUnlocks(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store, @Nonnull IArchetype archetype)
    {
        ArchetypeSignals.archetypeChanged(store, ref, archetype.getId());
        AbilityApi.settleUnlocks(store, ref, store.getExternalData().getWorld().getTick());
    }

    /** Add */
    public static class AddArchetypeCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<String> idArg;

        public AddArchetypeCommand()
        {
            super("add", "Add an archetype to the player");
            this.idArg = this.withRequiredArg("archetypeId", "Archetype ID", ArgTypes.STRING)
                    .withSuggestionOverride(new ArchetypeIdArgType());
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store,
                               @Nonnull Ref<EntityStore> ref, @Nonnull PlayerRef playerRef, @Nonnull World world)
        {
            IArchetype archetype = resolve(this.idArg.get(context), playerRef);
            if (archetype == null) return;

            ArchetypeComponent comp = store.ensureAndGetComponent(ref, ArchetypeComponent.getComponentType());
            int index = ArchetypeService.getIndex(archetype.getId());
            if (comp.has(index))
            {
                playerRef.sendMessage(Message.raw("Already has: " + archetype.getDisplayName()).color(Color.YELLOW));
                return;
            }
            comp.add(index);
            reevaluateUnlocks(ref, store, archetype);
            playerRef.sendMessage(Message.raw("Added archetype: " + archetype.getDisplayName()).color(Color.GREEN));
        }
    }

    /** Remove */
    public static class RemoveArchetypeCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<String> idArg;

        public RemoveArchetypeCommand()
        {
            super("remove", "Remove an archetype from the player");
            this.idArg = this.withRequiredArg("archetypeId", "Archetype ID", ArgTypes.STRING)
                    .withSuggestionOverride(new ArchetypeIdArgType());
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store,
                               @Nonnull Ref<EntityStore> ref, @Nonnull PlayerRef playerRef, @Nonnull World world)
        {
            IArchetype archetype = resolve(this.idArg.get(context), playerRef);
            if (archetype == null) return;

            ArchetypeComponent comp = store.ensureAndGetComponent(ref, ArchetypeComponent.getComponentType());
            int index = ArchetypeService.getIndex(archetype.getId());
            if (!comp.has(index))
            {
                playerRef.sendMessage(Message.raw("Doesn't have: " + archetype.getDisplayName()).color(Color.YELLOW));
                return;
            }
            comp.remove(index);
            // Losing one is a change too — an "Absent" gate opens on exactly this.
            reevaluateUnlocks(ref, store, archetype);
            playerRef.sendMessage(Message.raw("Removed archetype: " + archetype.getDisplayName()).color(Color.GREEN));
        }
    }

    /** Add Experience */
    public static class GrantArchetypeXpCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<String> idArg;
        private final RequiredArg<Integer> amountArg;

        public GrantArchetypeXpCommand()
        {
            super("grantxp", "Grant XP to an archetype");
            this.idArg = this.withRequiredArg("archetypeId", "Archetype ID", ArgTypes.STRING)
                    .withSuggestionOverride(new ArchetypeIdArgType());
            this.amountArg = this.withRequiredArg("amount", "Amount of XP to grant", ArgTypes.INTEGER);
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store,
                               @Nonnull Ref<EntityStore> ref, @Nonnull PlayerRef playerRef, @Nonnull World world)
        {
            IArchetype archetype = resolve(this.idArg.get(context), playerRef);
            if (archetype == null) return;
            int amount = this.amountArg.get(context);

            ArchetypeComponent comp = store.ensureAndGetComponent(ref, ArchetypeComponent.getComponentType());
            int index = ArchetypeService.getIndex(archetype.getId());
            comp.add(index); // ensure present so addXp applies
            int oldLevel = comp.getLevel(index);
            comp.addXp(index, amount);
            int newLevel = comp.getLevel(index);

            reevaluateUnlocks(ref, store, archetype);

            String msg = "Granted " + amount + " XP to " + archetype.getDisplayName()
                    + " (XP: " + comp.getXp(index) + ", Level: " + newLevel + ")";
            if (newLevel != oldLevel) msg += " - LEVELED UP from " + oldLevel + " to " + newLevel + "!";
            playerRef.sendMessage(Message.raw(msg).color(newLevel != oldLevel ? Color.YELLOW : Color.GREEN));
        }
    }

    /** Remove Experience */
    public static class RemoveArchetypeXpCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<String> idArg;
        private final RequiredArg<Integer> amountArg;

        public RemoveArchetypeXpCommand()
        {
            super("removexp", "Remove XP from an archetype");
            this.idArg = this.withRequiredArg("archetypeId", "Archetype ID", ArgTypes.STRING)
                    .withSuggestionOverride(new ArchetypeIdArgType());
            this.amountArg = this.withRequiredArg("amount", "Amount of XP to remove", ArgTypes.INTEGER);
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store,
                               @Nonnull Ref<EntityStore> ref, @Nonnull PlayerRef playerRef, @Nonnull World world)
        {
            IArchetype archetype = resolve(this.idArg.get(context), playerRef);
            if (archetype == null) return;
            int amount = this.amountArg.get(context);

            ArchetypeComponent comp = store.ensureAndGetComponent(ref, ArchetypeComponent.getComponentType());
            int index = ArchetypeService.getIndex(archetype.getId());
            if (!comp.has(index))
            {
                playerRef.sendMessage(Message.raw("Doesn't have: " + archetype.getDisplayName()).color(Color.YELLOW));
                return;
            }
            int oldLevel = comp.getLevel(index);
            int remove = Math.clamp(amount, 0, comp.getXp(index)); // clamp so XP never goes negative
            comp.addXp(index, -remove);
            int newLevel = comp.getLevel(index);

            reevaluateUnlocks(ref, store, archetype);

            String msg = "Removed " + remove + " XP from " + archetype.getDisplayName()
                    + " (XP: " + comp.getXp(index) + ", Level: " + newLevel + ")";
            if (newLevel != oldLevel) msg += " - dropped from " + oldLevel + " to " + newLevel + ".";
            playerRef.sendMessage(Message.raw(msg).color(Color.GREEN));
        }
    }
}
