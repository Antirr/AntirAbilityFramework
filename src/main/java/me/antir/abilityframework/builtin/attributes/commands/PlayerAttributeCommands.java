package me.antir.abilityframework.builtin.attributes.commands;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.arguments.system.DefaultArg;
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractCommandCollection;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractTargetPlayerCommand;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Collections;

public class PlayerAttributeCommands extends AbstractCommandCollection
{
    public PlayerAttributeCommands()
    {
        super("player", "Player attribute admin commands");
        this.setPermissionGroups("hytale:Builder");
        this.addSubCommand(new GetCommand());
        this.addSubCommand(new DumpCommand());
        this.addSubCommand(new SetBaseCommand());
        this.addSubCommand(new AdjustBaseCommand());
        this.addSubCommand(new SetCurrentCommand());
        this.addSubCommand(new AdjustCurrentCommand());
        this.addSubCommand(new AddModifierCommand());
        this.addSubCommand(new RemoveModifierCommand());
        this.addSubCommand(new ClearModifiersCommand());
        this.addSubCommand(new ResetCommand());
    }

    // ── get ───────────────────────────────────────────────────────────────────

    public static class GetCommand extends AbstractTargetPlayerCommand
    {
        @Nonnull
        private final RequiredArg<String> attrNameArg = this.withRequiredArg(
                "attrName", "Attribute type ID", ArgTypes.STRING)
                .withSuggestionOverride(new EntityAttributeCommands.AttributeNameArgType());

        public GetCommand() { super("get", "Get the base and current value of an attribute"); }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nullable Ref<EntityStore> sourceRef,
                               @Nonnull Ref<EntityStore> ref, @Nonnull PlayerRef playerRef,
                               @Nonnull World world, @Nonnull Store<EntityStore> store)
        {
            EntityAttributeCommands.GetCommand.getEntityAttribute(
                    context, Collections.singletonList(ref), attrNameArg.get(context), store);
        }
    }

    // ── dump ──────────────────────────────────────────────────────────────────

    public static class DumpCommand extends AbstractTargetPlayerCommand
    {
        public DumpCommand() { super("dump", "Dump all attributes and their values"); }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nullable Ref<EntityStore> sourceRef,
                               @Nonnull Ref<EntityStore> ref, @Nonnull PlayerRef playerRef,
                               @Nonnull World world, @Nonnull Store<EntityStore> store)
        {
            EntityAttributeCommands.DumpCommand.dumpEntityAttributes(
                    context, Collections.singletonList(ref), store);
        }
    }

    // ── setbase ───────────────────────────────────────────────────────────────

    public static class SetBaseCommand extends AbstractTargetPlayerCommand
    {
        @Nonnull
        private final RequiredArg<String> attrNameArg = this.withRequiredArg(
                "attrName", "Attribute type ID", ArgTypes.STRING)
                .withSuggestionOverride(new EntityAttributeCommands.AttributeNameArgType());
        @Nonnull
        private final RequiredArg<String> valueArg = this.withRequiredArg(
                "value", "New base value (number)", ArgTypes.STRING);

        public SetBaseCommand() { super("setbase", "Set the base value of an attribute"); }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nullable Ref<EntityStore> sourceRef,
                               @Nonnull Ref<EntityStore> ref, @Nonnull PlayerRef playerRef,
                               @Nonnull World world, @Nonnull Store<EntityStore> store)
        {
            EntityAttributeCommands.SetBaseCommand.setEntityAttributeBase(
                    context, Collections.singletonList(ref), attrNameArg.get(context), valueArg.get(context), store);
        }
    }

    // ── adjustbase ────────────────────────────────────────────────────────────

    public static class AdjustBaseCommand extends AbstractTargetPlayerCommand
    {
        @Nonnull
        private final RequiredArg<String> attrNameArg = this.withRequiredArg(
                "attrName", "Attribute type ID", ArgTypes.STRING)
                .withSuggestionOverride(new EntityAttributeCommands.AttributeNameArgType());
        @Nonnull
        private final RequiredArg<String> deltaArg = this.withRequiredArg(
                "delta", "Amount to add to base (number, negative to subtract)", ArgTypes.STRING);

        public AdjustBaseCommand() { super("adjustbase", "Add a delta to the base value of an attribute"); }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nullable Ref<EntityStore> sourceRef,
                               @Nonnull Ref<EntityStore> ref, @Nonnull PlayerRef playerRef,
                               @Nonnull World world, @Nonnull Store<EntityStore> store)
        {
            EntityAttributeCommands.AdjustBaseCommand.adjustEntityAttributeBase(
                    context, Collections.singletonList(ref), attrNameArg.get(context), deltaArg.get(context), store);
        }
    }

    // ── setcurrent ────────────────────────────────────────────────────────────

    public static class SetCurrentCommand extends AbstractTargetPlayerCommand
    {
        @Nonnull
        private final RequiredArg<String> attrNameArg = this.withRequiredArg(
                "attrName", "Attribute type ID", ArgTypes.STRING)
                .withSuggestionOverride(new EntityAttributeCommands.AttributeNameArgType());
        @Nonnull
        private final RequiredArg<String> valueArg = this.withRequiredArg(
                "value", "New current value (number, clamped to [0, max])", ArgTypes.STRING);

        public SetCurrentCommand() { super("setcurrent", "Set the current (live) value of an attribute"); }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nullable Ref<EntityStore> sourceRef,
                               @Nonnull Ref<EntityStore> ref, @Nonnull PlayerRef playerRef,
                               @Nonnull World world, @Nonnull Store<EntityStore> store)
        {
            EntityAttributeCommands.SetCurrentCommand.setEntityAttributeCurrent(
                    context, Collections.singletonList(ref), attrNameArg.get(context), valueArg.get(context), store);
        }
    }

    // ── adjustcurrent ─────────────────────────────────────────────────────────

    public static class AdjustCurrentCommand extends AbstractTargetPlayerCommand
    {
        @Nonnull
        private final RequiredArg<String> attrNameArg = this.withRequiredArg(
                "attrName", "Attribute type ID", ArgTypes.STRING)
                .withSuggestionOverride(new EntityAttributeCommands.AttributeNameArgType());
        @Nonnull
        private final RequiredArg<String> deltaArg = this.withRequiredArg(
                "delta", "Amount to add to current value (number, negative to subtract)", ArgTypes.STRING);

        public AdjustCurrentCommand() { super("adjustcurrent", "Add a delta to the current (live) value of an attribute"); }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nullable Ref<EntityStore> sourceRef,
                               @Nonnull Ref<EntityStore> ref, @Nonnull PlayerRef playerRef,
                               @Nonnull World world, @Nonnull Store<EntityStore> store)
        {
            EntityAttributeCommands.AdjustCurrentCommand.adjustEntityAttributeCurrent(
                    context, Collections.singletonList(ref), attrNameArg.get(context), deltaArg.get(context), store);
        }
    }

    // ── addmodifier ───────────────────────────────────────────────────────────

    public static class AddModifierCommand extends AbstractTargetPlayerCommand
    {
        @Nonnull
        private final RequiredArg<String> attrNameArg = this.withRequiredArg(
                "attrName", "Attribute type ID", ArgTypes.STRING)
                .withSuggestionOverride(new EntityAttributeCommands.AttributeNameArgType());
        @Nonnull
        private final RequiredArg<String> keyArg = this.withRequiredArg(
                "key", "Unique modifier key (used for later removal)", ArgTypes.STRING);
        @Nonnull
        private final RequiredArg<String> opArg = this.withRequiredArg(
                "op", "Operation: ADDITIVE, MULTIPLICATIVE, or OVERRIDE", ArgTypes.STRING)
                .withSuggestionOverride(new EntityAttributeCommands.ModifierOpArgType());
        @Nonnull
        private final RequiredArg<String> targetArg = this.withRequiredArg(
                "target", "Target phase: BASE or VALUE", ArgTypes.STRING)
                .withSuggestionOverride(new EntityAttributeCommands.ModifierTargetArgType());
        @Nonnull
        private final RequiredArg<String> amountArg = this.withRequiredArg(
                "amount", "Modifier amount (number; for MULTIPLICATIVE: 0.25 = +25%)", ArgTypes.STRING);
        @Nonnull
        private final RequiredArg<String> applicationTypeArg = this.withRequiredArg(
                "applicationType", "PERSISTENT (stored, removable by key) or INSTANT (applies directly to base, not stored)",
                ArgTypes.STRING)
                .withSuggestionOverride(new EntityAttributeCommands.ApplicationTypeArgType());
        @Nonnull
        private final DefaultArg<String> persistenceArg = this.withDefaultArg(
                "persistence", "CLEAR (dropped by the death wipe) or KEEP (survives death, like a trait or title grant)",
                new EntityAttributeCommands.PersistenceTypeArgType(), "CLEAR", "CLEAR");

        public AddModifierCommand() { super("addmodifier", "Add a named modifier to an attribute"); }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nullable Ref<EntityStore> sourceRef,
                               @Nonnull Ref<EntityStore> ref, @Nonnull PlayerRef playerRef,
                               @Nonnull World world, @Nonnull Store<EntityStore> store)
        {
            EntityAttributeCommands.AddModifierCommand.addEntityAttributeModifier(
                    context, Collections.singletonList(ref), attrNameArg.get(context), keyArg.get(context),
                    opArg.get(context), targetArg.get(context), amountArg.get(context),
                    applicationTypeArg.get(context), persistenceArg.get(context), store);
        }
    }

    // ── removemodifier ────────────────────────────────────────────────────────

    public static class RemoveModifierCommand extends AbstractTargetPlayerCommand
    {
        @Nonnull
        private final RequiredArg<String> attrNameArg = this.withRequiredArg(
                "attrName", "Attribute type ID", ArgTypes.STRING)
                .withSuggestionOverride(new EntityAttributeCommands.AttributeNameArgType());
        @Nonnull
        private final RequiredArg<String> keyArg = this.withRequiredArg(
                "key", "Modifier key to remove", ArgTypes.STRING);

        public RemoveModifierCommand() { super("removemodifier", "Remove a named modifier from an attribute"); }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nullable Ref<EntityStore> sourceRef,
                               @Nonnull Ref<EntityStore> ref, @Nonnull PlayerRef playerRef,
                               @Nonnull World world, @Nonnull Store<EntityStore> store)
        {
            EntityAttributeCommands.RemoveModifierCommand.removeEntityAttributeModifier(
                    context, Collections.singletonList(ref), attrNameArg.get(context), keyArg.get(context), store);
        }
    }

    // ── clearmodifiers ────────────────────────────────────────────────────────

    public static class ClearModifiersCommand extends AbstractTargetPlayerCommand
    {
        @Nonnull
        private final RequiredArg<String> attrNameArg = this.withRequiredArg(
                "attrName", "Attribute type ID", ArgTypes.STRING)
                .withSuggestionOverride(new EntityAttributeCommands.AttributeNameArgType());

        public ClearModifiersCommand() { super("clearmodifiers", "Clear all modifiers from an attribute"); }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nullable Ref<EntityStore> sourceRef,
                               @Nonnull Ref<EntityStore> ref, @Nonnull PlayerRef playerRef,
                               @Nonnull World world, @Nonnull Store<EntityStore> store)
        {
            EntityAttributeCommands.ClearModifiersCommand.clearEntityAttributeModifiers(
                    context, Collections.singletonList(ref), attrNameArg.get(context), store);
        }
    }

    // ── reset ─────────────────────────────────────────────────────────────────

    public static class ResetCommand extends AbstractTargetPlayerCommand
    {
        @Nonnull
        private final RequiredArg<String> attrNameArg = this.withRequiredArg(
                "attrName", "Attribute type ID", ArgTypes.STRING)
                .withSuggestionOverride(new EntityAttributeCommands.AttributeNameArgType());

        public ResetCommand()
        {
            super("reset", "Reset an attribute to its type default (clears modifiers, restores base and current)");
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nullable Ref<EntityStore> sourceRef,
                               @Nonnull Ref<EntityStore> ref, @Nonnull PlayerRef playerRef,
                               @Nonnull World world, @Nonnull Store<EntityStore> store)
        {
            EntityAttributeCommands.ResetCommand.resetEntityAttribute(
                    context, Collections.singletonList(ref), attrNameArg.get(context), store);
        }
    }
}
