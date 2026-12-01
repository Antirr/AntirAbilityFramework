package me.antir.abilityframework.builtin.attributes.commands;

import com.hypixel.hytale.common.util.StringUtil;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.CommandSender;
import com.hypixel.hytale.server.core.command.system.CommandUtil;
import com.hypixel.hytale.server.core.command.system.ParseResult;
import com.hypixel.hytale.server.core.command.system.arguments.system.DefaultArg;
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.arguments.types.SingleArgumentType;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractCommandCollection;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractTargetEntityCommand;
import com.hypixel.hytale.server.core.command.system.suggestion.SuggestionResult;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.attributes.api.AttributeService;
import me.antir.abilityframework.builtin.attributes.components.EntityAttributeMap;
import me.antir.abilityframework.builtin.attributes.data.AttributeModifier;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeType;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeValue;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.awt.Color;
import java.util.List;

public class EntityAttributeCommands extends AbstractCommandCollection
{
    public EntityAttributeCommands()
    {
        super("entity", "Entity attribute admin commands");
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

    // ── Shared helpers ────────────────────────────────────────────────────────

    static int resolveTypeIndex(@Nonnull CommandContext context, @Nonnull String attrName)
    {
        int idx = EntityAttributeType.getIndex(attrName);
        if (idx == -1)
        {
            context.sendMessage(Message.raw("Attribute not found: '" + attrName + "'").color(Color.RED));
            context.sendMessage(Message.raw("Did you mean: " + StringUtil.sortByFuzzyDistance(
                    attrName, EntityAttributeType.getAssetMap().getAssetMap().keySet(),
                    CommandUtil.RECOMMEND_COUNT).toString()).color(Color.GRAY));
        }
        return idx;
    }

    static boolean checkMap(@Nonnull CommandContext context, @Nullable EntityAttributeMap map,
                             @Nonnull String attrName, int typeIndex)
    {
        if (map == null)
        {
            context.sendMessage(Message.raw("Entity has no attribute map").color(Color.RED));
            return false;
        }
        if (map.get(typeIndex) == null)
        {
            context.sendMessage(Message.raw("Entity has no value for: " + attrName).color(Color.RED));
            return false;
        }
        return true;
    }

    // ── Suggestion argument types ─────────────────────────────────────────────

    public static class AttributeNameArgType extends SingleArgumentType<String>
    {
        public AttributeNameArgType() { super("attrName", "<attribute-id>"); }

        @Nullable @Override
        public String parse(@Nonnull String input, @Nonnull ParseResult result) { return input; }

        @Override
        public void suggest(@Nonnull CommandSender sender, @Nonnull String text,
                            int numTyped, @Nonnull SuggestionResult result)
        {
            for (String id : EntityAttributeType.getAssetMap().getAssetMap().keySet())
                result.suggest(id);
        }
    }

    public static class ModifierOpArgType extends SingleArgumentType<String>
    {
        public ModifierOpArgType() { super("op", "<ADDITIVE|MULTIPLICATIVE|OVERRIDE>"); }

        @Nullable @Override
        public String parse(@Nonnull String input, @Nonnull ParseResult result) { return input; }

        @Override
        public void suggest(@Nonnull CommandSender sender, @Nonnull String text,
                            int numTyped, @Nonnull SuggestionResult result)
        {
            result.suggest("ADDITIVE");
            result.suggest("MULTIPLICATIVE");
            result.suggest("OVERRIDE");
        }
    }

    public static class ApplicationTypeArgType extends SingleArgumentType<String>
    {
        public ApplicationTypeArgType() { super("applicationType", "<PERSISTENT|INSTANT>"); }

        @Nullable @Override
        public String parse(@Nonnull String input, @Nonnull ParseResult result) { return input; }

        @Override
        public void suggest(@Nonnull CommandSender sender, @Nonnull String text,
                            int numTyped, @Nonnull SuggestionResult result)
        {
            result.suggest("PERSISTENT");
            result.suggest("INSTANT");
        }
    }

    public static class PersistenceTypeArgType extends SingleArgumentType<String>
    {
        public PersistenceTypeArgType() { super("persistence", "<CLEAR|KEEP>"); }

        @Nullable @Override
        public String parse(@Nonnull String input, @Nonnull ParseResult result) { return input; }

        @Override
        public void suggest(@Nonnull CommandSender sender, @Nonnull String text,
                            int numTyped, @Nonnull SuggestionResult result)
        {
            result.suggest("CLEAR");
            result.suggest("KEEP");
        }
    }

    public static class ModifierTargetArgType extends SingleArgumentType<String>
    {
        public ModifierTargetArgType() { super("target", "<BASE|VALUE>"); }

        @Nullable @Override
        public String parse(@Nonnull String input, @Nonnull ParseResult result) { return input; }

        @Override
        public void suggest(@Nonnull CommandSender sender, @Nonnull String text,
                            int numTyped, @Nonnull SuggestionResult result)
        {
            result.suggest("BASE");
            result.suggest("VALUE");
        }
    }

    // ── get ───────────────────────────────────────────────────────────────────

    public static class GetCommand extends AbstractTargetEntityCommand
    {
        @Nonnull
        private final RequiredArg<String> attrNameArg = this.withRequiredArg(
                "attrName", "Attribute type ID", ArgTypes.STRING)
                .withSuggestionOverride(new AttributeNameArgType());

        public GetCommand() { super("get", "Get the base and current value of an attribute"); }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull List<Ref<EntityStore>> entities,
                               @Nonnull World world, @Nonnull Store<EntityStore> store)
        {
            getEntityAttribute(context, entities, attrNameArg.get(context), store);
        }

        public static void getEntityAttribute(@Nonnull CommandContext context,
                                              @Nonnull List<Ref<EntityStore>> entities,
                                              @Nonnull String attrName,
                                              @Nonnull Store<EntityStore> store)
        {
            int typeIndex = resolveTypeIndex(context, attrName);
            if (typeIndex == -1) return;
            for (Ref<EntityStore> ref : entities)
            {
                EntityAttributeMap map = store.getComponent(ref, EntityAttributeMap.getComponentType());
                if (!checkMap(context, map, attrName, typeIndex)) continue;
                EntityAttributeValue attr = map.get(typeIndex);
                context.sendMessage(Message.raw(
                        "[" + attrName + "] current=" + attr.getValue() + ", base=" + attr.getBase()
                                + " (" + attr.getModifiers().size() + " modifiers)"
                ).color(Color.WHITE));
            }
        }
    }

    // ── dump ──────────────────────────────────────────────────────────────────

    public static class DumpCommand extends AbstractTargetEntityCommand
    {
        public DumpCommand() { super("dump", "Dump all attributes and their values"); }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull List<Ref<EntityStore>> entities,
                               @Nonnull World world, @Nonnull Store<EntityStore> store)
        {
            dumpEntityAttributes(context, entities, store);
        }

        public static void dumpEntityAttributes(@Nonnull CommandContext context,
                                                @Nonnull List<Ref<EntityStore>> entities,
                                                @Nonnull Store<EntityStore> store)
        {
            for (Ref<EntityStore> ref : entities)
            {
                EntityAttributeMap map = store.getComponent(ref, EntityAttributeMap.getComponentType());
                if (map == null) { context.sendMessage(Message.raw("Entity has no attribute map").color(Color.RED)); continue; }
                EntityAttributeValue[] values = map.getValues();
                if (values.length == 0) { context.sendMessage(Message.raw("No attributes loaded").color(Color.GRAY)); continue; }
                context.sendMessage(Message.raw("Attributes (" + values.length + "):").color(Color.WHITE));
                for (EntityAttributeValue attr : values)
                {
                    if (attr == null) continue;
                    String id = attr.getTypeId() != null ? attr.getTypeId() : "#" + attr.getIndex();
                    String modInfo = attr.getModifiers().isEmpty() ? "" : " (" + attr.getModifiers().size() + " mod)";
                    context.sendMessage(Message.raw(
                            "  [" + id + "] current=" + attr.getValue() + ", base=" + attr.getBase() + modInfo
                    ).color(Color.GRAY));
                }
            }
        }
    }

    // ── setbase ───────────────────────────────────────────────────────────────

    public static class SetBaseCommand extends AbstractTargetEntityCommand
    {
        @Nonnull
        private final RequiredArg<String> attrNameArg = this.withRequiredArg(
                "attrName", "Attribute type ID", ArgTypes.STRING)
                .withSuggestionOverride(new AttributeNameArgType());
        @Nonnull
        private final RequiredArg<String> valueArg = this.withRequiredArg(
                "value", "New base value (number)", ArgTypes.STRING);

        public SetBaseCommand() { super("setbase", "Set the base value of an attribute"); }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull List<Ref<EntityStore>> entities,
                               @Nonnull World world, @Nonnull Store<EntityStore> store)
        {
            setEntityAttributeBase(context, entities, attrNameArg.get(context), valueArg.get(context), store);
        }

        public static void setEntityAttributeBase(@Nonnull CommandContext context,
                                                  @Nonnull List<Ref<EntityStore>> entities,
                                                  @Nonnull String attrName,
                                                  @Nonnull String valueStr,
                                                  @Nonnull Store<EntityStore> store)
        {
            int typeIndex = resolveTypeIndex(context, attrName);
            if (typeIndex == -1) return;
            double value;
            try { value = Double.parseDouble(valueStr); }
            catch (NumberFormatException e) { context.sendMessage(Message.raw("Invalid value: " + valueStr).color(Color.RED)); return; }
            for (Ref<EntityStore> ref : entities)
            {
                EntityAttributeMap map = store.getComponent(ref, EntityAttributeMap.getComponentType());
                if (!checkMap(context, map, attrName, typeIndex)) continue;
                AttributeService.setBase(ref, store, typeIndex, value);
                context.sendMessage(Message.raw(
                        "[" + attrName + "] base=" + value + ", current=" + AttributeService.getValue(ref, store, typeIndex)
                ).color(Color.WHITE));
            }
        }
    }

    // ── adjustbase ────────────────────────────────────────────────────────────

    public static class AdjustBaseCommand extends AbstractTargetEntityCommand
    {
        @Nonnull
        private final RequiredArg<String> attrNameArg = this.withRequiredArg(
                "attrName", "Attribute type ID", ArgTypes.STRING)
                .withSuggestionOverride(new AttributeNameArgType());
        @Nonnull
        private final RequiredArg<String> deltaArg = this.withRequiredArg(
                "delta", "Amount to add to base (number, negative to subtract)", ArgTypes.STRING);

        public AdjustBaseCommand() { super("adjustbase", "Add a delta to the base value of an attribute"); }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull List<Ref<EntityStore>> entities,
                               @Nonnull World world, @Nonnull Store<EntityStore> store)
        {
            adjustEntityAttributeBase(context, entities, attrNameArg.get(context), deltaArg.get(context), store);
        }

        public static void adjustEntityAttributeBase(@Nonnull CommandContext context,
                                                     @Nonnull List<Ref<EntityStore>> entities,
                                                     @Nonnull String attrName,
                                                     @Nonnull String deltaStr,
                                                     @Nonnull Store<EntityStore> store)
        {
            int typeIndex = resolveTypeIndex(context, attrName);
            if (typeIndex == -1) return;
            double delta;
            try { delta = Double.parseDouble(deltaStr); }
            catch (NumberFormatException e) { context.sendMessage(Message.raw("Invalid delta: " + deltaStr).color(Color.RED)); return; }
            for (Ref<EntityStore> ref : entities)
            {
                EntityAttributeMap map = store.getComponent(ref, EntityAttributeMap.getComponentType());
                if (!checkMap(context, map, attrName, typeIndex)) continue;
                AttributeService.adjustBase(ref, store, typeIndex, delta);
                context.sendMessage(Message.raw(
                        "[" + attrName + "] base adjusted by " + delta
                                + " → base=" + AttributeService.getBase(ref, store, typeIndex)
                                + ", current=" + AttributeService.getValue(ref, store, typeIndex)
                ).color(Color.WHITE));
            }
        }
    }

    // ── setcurrent ────────────────────────────────────────────────────────────

    public static class SetCurrentCommand extends AbstractTargetEntityCommand
    {
        @Nonnull
        private final RequiredArg<String> attrNameArg = this.withRequiredArg(
                "attrName", "Attribute type ID", ArgTypes.STRING)
                .withSuggestionOverride(new AttributeNameArgType());
        @Nonnull
        private final RequiredArg<String> valueArg = this.withRequiredArg(
                "value", "New current value (number, clamped to [0, max])", ArgTypes.STRING);

        public SetCurrentCommand() { super("setcurrent", "Set the current (live) value of an attribute"); }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull List<Ref<EntityStore>> entities,
                               @Nonnull World world, @Nonnull Store<EntityStore> store)
        {
            setEntityAttributeCurrent(context, entities, attrNameArg.get(context), valueArg.get(context), store);
        }

        public static void setEntityAttributeCurrent(@Nonnull CommandContext context,
                                                     @Nonnull List<Ref<EntityStore>> entities,
                                                     @Nonnull String attrName,
                                                     @Nonnull String valueStr,
                                                     @Nonnull Store<EntityStore> store)
        {
            int typeIndex = resolveTypeIndex(context, attrName);
            if (typeIndex == -1) return;
            double value;
            try { value = Double.parseDouble(valueStr); }
            catch (NumberFormatException e) { context.sendMessage(Message.raw("Invalid value: " + valueStr).color(Color.RED)); return; }
            for (Ref<EntityStore> ref : entities)
            {
                EntityAttributeMap map = store.getComponent(ref, EntityAttributeMap.getComponentType());
                if (!checkMap(context, map, attrName, typeIndex)) continue;
                AttributeService.setCurrent(ref, store, typeIndex, value);
                context.sendMessage(Message.raw(
                        "[" + attrName + "] current=" + AttributeService.getValue(ref, store, typeIndex)
                ).color(Color.WHITE));
            }
        }
    }

    // ── adjustcurrent ─────────────────────────────────────────────────────────

    public static class AdjustCurrentCommand extends AbstractTargetEntityCommand
    {
        @Nonnull
        private final RequiredArg<String> attrNameArg = this.withRequiredArg(
                "attrName", "Attribute type ID", ArgTypes.STRING)
                .withSuggestionOverride(new AttributeNameArgType());
        @Nonnull
        private final RequiredArg<String> deltaArg = this.withRequiredArg(
                "delta", "Amount to add to current value (number, negative to subtract)", ArgTypes.STRING);

        public AdjustCurrentCommand() { super("adjustcurrent", "Add a delta to the current (live) value of an attribute"); }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull List<Ref<EntityStore>> entities,
                               @Nonnull World world, @Nonnull Store<EntityStore> store)
        {
            adjustEntityAttributeCurrent(context, entities, attrNameArg.get(context), deltaArg.get(context), store);
        }

        public static void adjustEntityAttributeCurrent(@Nonnull CommandContext context,
                                                        @Nonnull List<Ref<EntityStore>> entities,
                                                        @Nonnull String attrName,
                                                        @Nonnull String deltaStr,
                                                        @Nonnull Store<EntityStore> store)
        {
            int typeIndex = resolveTypeIndex(context, attrName);
            if (typeIndex == -1) return;
            double delta;
            try { delta = Double.parseDouble(deltaStr); }
            catch (NumberFormatException e) { context.sendMessage(Message.raw("Invalid delta: " + deltaStr).color(Color.RED)); return; }
            for (Ref<EntityStore> ref : entities)
            {
                EntityAttributeMap map = store.getComponent(ref, EntityAttributeMap.getComponentType());
                if (!checkMap(context, map, attrName, typeIndex)) continue;
                AttributeService.adjustCurrent(ref, store, typeIndex, delta);
                context.sendMessage(Message.raw(
                        "[" + attrName + "] current adjusted by " + delta
                                + " → current=" + AttributeService.getValue(ref, store, typeIndex)
                ).color(Color.WHITE));
            }
        }
    }

    // ── addmodifier ───────────────────────────────────────────────────────────

    /**
     * Note the two arguments that sound alike and are not. {@code applicationType} is PERSISTENT vs
     * INSTANT — whether the modifier is stored under its key at all, or folded straight into the base
     * and forgotten. {@code --persistence} is CLEAR vs KEEP — whether a stored modifier survives the
     * death wipe {@code AttributeDeathSystem} runs. The default is CLEAR, matching
     * {@link AttributeModifier}'s own default, so a command-added modifier is temporary session state
     * unless asked otherwise; pass {@code --persistence=KEEP} to test the shape traits, titles and
     * skill-tree nodes use. Ignored for INSTANT, which stores nothing to keep.
     */
    public static class AddModifierCommand extends AbstractTargetEntityCommand
    {
        @Nonnull
        private final RequiredArg<String> attrNameArg = this.withRequiredArg(
                "attrName", "Attribute type ID", ArgTypes.STRING)
                .withSuggestionOverride(new AttributeNameArgType());
        @Nonnull
        private final RequiredArg<String> keyArg = this.withRequiredArg(
                "key", "Unique modifier key (used for later removal)", ArgTypes.STRING);
        @Nonnull
        private final RequiredArg<String> opArg = this.withRequiredArg(
                "op", "Operation: ADDITIVE, MULTIPLICATIVE, or OVERRIDE", ArgTypes.STRING)
                .withSuggestionOverride(new ModifierOpArgType());
        @Nonnull
        private final RequiredArg<String> targetArg = this.withRequiredArg(
                "target", "Target phase: BASE or VALUE", ArgTypes.STRING)
                .withSuggestionOverride(new ModifierTargetArgType());
        @Nonnull
        private final RequiredArg<String> amountArg = this.withRequiredArg(
                "amount", "Modifier amount (number; for MULTIPLICATIVE: 0.25 = +25%)", ArgTypes.STRING);
        @Nonnull
        private final RequiredArg<String> applicationTypeArg = this.withRequiredArg(
                "applicationType", "PERSISTENT (stored, removable by key) or INSTANT (applies directly to base, not stored)",
                ArgTypes.STRING)
                .withSuggestionOverride(new ApplicationTypeArgType());
        @Nonnull
        private final DefaultArg<String> persistenceArg = this.withDefaultArg(
                "persistence", "CLEAR (dropped by the death wipe) or KEEP (survives death, like a trait or title grant)",
                new PersistenceTypeArgType(), "CLEAR", "CLEAR");

        public AddModifierCommand() { super("addmodifier", "Add a named modifier to an attribute"); }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull List<Ref<EntityStore>> entities,
                               @Nonnull World world, @Nonnull Store<EntityStore> store)
        {
            addEntityAttributeModifier(context, entities, attrNameArg.get(context), keyArg.get(context),
                    opArg.get(context), targetArg.get(context), amountArg.get(context),
                    applicationTypeArg.get(context), persistenceArg.get(context), store);
        }

        public static void addEntityAttributeModifier(@Nonnull CommandContext context,
                                                      @Nonnull List<Ref<EntityStore>> entities,
                                                      @Nonnull String attrName,
                                                      @Nonnull String key,
                                                      @Nonnull String opStr,
                                                      @Nonnull String targetStr,
                                                      @Nonnull String amountStr,
                                                      @Nonnull String applicationTypeStr,
                                                      @Nonnull String persistenceStr,
                                                      @Nonnull Store<EntityStore> store)
        {
            int typeIndex = resolveTypeIndex(context, attrName);
            if (typeIndex == -1) return;
            AttributeModifier.ModifierOp op;
            try { op = AttributeModifier.ModifierOp.valueOf(opStr.toUpperCase()); }
            catch (IllegalArgumentException e)
            {
                context.sendMessage(Message.raw("Invalid op '" + opStr + "'. Use: ADDITIVE, MULTIPLICATIVE, OVERRIDE").color(Color.RED));
                return;
            }
            AttributeModifier.ModifierTarget target;
            try { target = AttributeModifier.ModifierTarget.valueOf(targetStr.toUpperCase()); }
            catch (IllegalArgumentException e)
            {
                context.sendMessage(Message.raw("Invalid target '" + targetStr + "'. Use: BASE, VALUE").color(Color.RED));
                return;
            }
            double amount;
            try { amount = Double.parseDouble(amountStr); }
            catch (NumberFormatException e) { context.sendMessage(Message.raw("Invalid amount: " + amountStr).color(Color.RED)); return; }
            AttributeModifier.ApplicationType applicationType;
            try { applicationType = AttributeModifier.ApplicationType.valueOf(applicationTypeStr.toUpperCase()); }
            catch (IllegalArgumentException e)
            {
                context.sendMessage(Message.raw("Invalid applicationType '" + applicationTypeStr + "'. Use: PERSISTENT, INSTANT").color(Color.RED));
                return;
            }
            AttributeModifier.PersistenceType persistence;
            try { persistence = AttributeModifier.PersistenceType.valueOf(persistenceStr.toUpperCase()); }
            catch (IllegalArgumentException e)
            {
                context.sendMessage(Message.raw("Invalid persistence '" + persistenceStr + "'. Use: CLEAR, KEEP").color(Color.RED));
                return;
            }

            AttributeModifier modifier = new AttributeModifier(amount, op, target, applicationType, persistence);
            for (Ref<EntityStore> ref : entities)
            {
                EntityAttributeMap map = store.getComponent(ref, EntityAttributeMap.getComponentType());
                if (!checkMap(context, map, attrName, typeIndex)) continue;
                if (applicationType == AttributeModifier.ApplicationType.INSTANT)
                {
                    // Nothing is stored, so there is nothing for a death wipe to reach — say so rather
                    // than let a --persistence=KEEP look like it took effect.
                    if (persistence == AttributeModifier.PersistenceType.KEEP)
                    {
                        context.sendMessage(Message.raw(
                                "Note: persistence is ignored for INSTANT — the amount lands on the base and no modifier is stored."
                        ).color(Color.YELLOW));
                    }
                    AttributeService.applyInstant(ref, store, typeIndex, modifier);
                    context.sendMessage(Message.raw(
                            "[" + attrName + "] instant modifier applied ("
                                    + op + "/" + target + "/" + amount + ") → base=" + AttributeService.getBase(ref, store, typeIndex)
                                    + ", current=" + AttributeService.getValue(ref, store, typeIndex)
                    ).color(Color.WHITE));
                }
                else
                {
                    AttributeService.putModifier(ref, store, typeIndex, key, modifier);
                    context.sendMessage(Message.raw(
                            "[" + attrName + "] modifier '" + key + "' added ("
                                    + op + "/" + target + "/" + amount + "/" + persistence + ") → current=" + AttributeService.getValue(ref, store, typeIndex)
                    ).color(Color.WHITE));
                }
            }
        }
    }

    // ── removemodifier ────────────────────────────────────────────────────────

    public static class RemoveModifierCommand extends AbstractTargetEntityCommand
    {
        @Nonnull
        private final RequiredArg<String> attrNameArg = this.withRequiredArg(
                "attrName", "Attribute type ID", ArgTypes.STRING)
                .withSuggestionOverride(new AttributeNameArgType());
        @Nonnull
        private final RequiredArg<String> keyArg = this.withRequiredArg(
                "key", "Modifier key to remove", ArgTypes.STRING);

        public RemoveModifierCommand() { super("removemodifier", "Remove a named modifier from an attribute"); }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull List<Ref<EntityStore>> entities,
                               @Nonnull World world, @Nonnull Store<EntityStore> store)
        {
            removeEntityAttributeModifier(context, entities, attrNameArg.get(context), keyArg.get(context), store);
        }

        public static void removeEntityAttributeModifier(@Nonnull CommandContext context,
                                                         @Nonnull List<Ref<EntityStore>> entities,
                                                         @Nonnull String attrName,
                                                         @Nonnull String key,
                                                         @Nonnull Store<EntityStore> store)
        {
            int typeIndex = resolveTypeIndex(context, attrName);
            if (typeIndex == -1) return;
            for (Ref<EntityStore> ref : entities)
            {
                EntityAttributeMap map = store.getComponent(ref, EntityAttributeMap.getComponentType());
                if (!checkMap(context, map, attrName, typeIndex)) continue;
                AttributeService.removeModifier(ref, store, typeIndex, key);
                context.sendMessage(Message.raw(
                        "[" + attrName + "] modifier '" + key + "' removed → current=" + AttributeService.getValue(ref, store, typeIndex)
                ).color(Color.WHITE));
            }
        }
    }

    // ── clearmodifiers ────────────────────────────────────────────────────────

    public static class ClearModifiersCommand extends AbstractTargetEntityCommand
    {
        @Nonnull
        private final RequiredArg<String> attrNameArg = this.withRequiredArg(
                "attrName", "Attribute type ID", ArgTypes.STRING)
                .withSuggestionOverride(new AttributeNameArgType());

        public ClearModifiersCommand() { super("clearmodifiers", "Clear all modifiers from an attribute"); }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull List<Ref<EntityStore>> entities,
                               @Nonnull World world, @Nonnull Store<EntityStore> store)
        {
            clearEntityAttributeModifiers(context, entities, attrNameArg.get(context), store);
        }

        public static void clearEntityAttributeModifiers(@Nonnull CommandContext context,
                                                         @Nonnull List<Ref<EntityStore>> entities,
                                                         @Nonnull String attrName,
                                                         @Nonnull Store<EntityStore> store)
        {
            int typeIndex = resolveTypeIndex(context, attrName);
            if (typeIndex == -1) return;
            for (Ref<EntityStore> ref : entities)
            {
                EntityAttributeMap map = store.getComponent(ref, EntityAttributeMap.getComponentType());
                if (!checkMap(context, map, attrName, typeIndex)) continue;
                AttributeService.clearModifiers(ref, store, typeIndex);
                context.sendMessage(Message.raw(
                        "[" + attrName + "] all modifiers cleared → current=" + AttributeService.getValue(ref, store, typeIndex)
                ).color(Color.WHITE));
            }
        }
    }

    // ── reset ─────────────────────────────────────────────────────────────────

    public static class ResetCommand extends AbstractTargetEntityCommand
    {
        @Nonnull
        private final RequiredArg<String> attrNameArg = this.withRequiredArg(
                "attrName", "Attribute type ID", ArgTypes.STRING)
                .withSuggestionOverride(new AttributeNameArgType());

        public ResetCommand()
        {
            super("reset", "Reset an attribute to its type default (clears modifiers, restores base and current)");
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull List<Ref<EntityStore>> entities,
                               @Nonnull World world, @Nonnull Store<EntityStore> store)
        {
            resetEntityAttribute(context, entities, attrNameArg.get(context), store);
        }

        public static void resetEntityAttribute(@Nonnull CommandContext context,
                                                @Nonnull List<Ref<EntityStore>> entities,
                                                @Nonnull String attrName,
                                                @Nonnull Store<EntityStore> store)
        {
            int typeIndex = resolveTypeIndex(context, attrName);
            if (typeIndex == -1) return;
            EntityAttributeType type = EntityAttributeType.get(typeIndex);
            if (type == null) { context.sendMessage(Message.raw("Attribute type not loaded: " + attrName).color(Color.RED)); return; }
            double defaultValue = type.getDefaultValue();
            for (Ref<EntityStore> ref : entities)
            {
                EntityAttributeMap map = store.getComponent(ref, EntityAttributeMap.getComponentType());
                if (!checkMap(context, map, attrName, typeIndex)) continue;
                AttributeService.clearModifiers(ref, store, typeIndex);
                AttributeService.setBase(ref, store, typeIndex, defaultValue);
                AttributeService.setCurrent(ref, store, typeIndex, defaultValue);
                context.sendMessage(Message.raw(
                        "[" + attrName + "] reset to default=" + defaultValue
                ).color(Color.WHITE));
            }
        }
    }
}
