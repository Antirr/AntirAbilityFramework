package me.antir.abilityframework.builtin.archetype.commands;

import com.hypixel.hytale.server.core.command.system.CommandSender;
import com.hypixel.hytale.server.core.command.system.ParseResult;
import com.hypixel.hytale.server.core.command.system.arguments.types.SingleArgumentType;
import com.hypixel.hytale.server.core.command.system.suggestion.SuggestionResult;
import me.antir.abilityframework.builtin.archetype.api.ArchetypeService;
import me.antir.abilityframework.builtin.archetype.data.IArchetype;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Argument type that offers every registered archetype id (classes / races / innate techniques) as
 * tab-completion. Mirrors {@code AbilityIdArgType}; attach to a string arg via
 * {@code withSuggestionOverride(new ArchetypeIdArgType())}.
 */
public class ArchetypeIdArgType extends SingleArgumentType<String>
{
    public ArchetypeIdArgType()
    {
        super("archetypeId", "<archetype-id>");
    }

    @Nullable
    @Override
    public String parse(@Nonnull String input, @Nonnull ParseResult parseResult) {
        return input;
    }

    @Override
    public void suggest(@Nonnull CommandSender sender, @Nonnull String textAlreadyEntered, int numParametersTyped, @Nonnull SuggestionResult result)
    {
        for (IArchetype archetype : ArchetypeService.all())
        {
            result.suggest(archetype.getId());
        }
    }
}
