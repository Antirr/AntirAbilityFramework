package me.antir.abilityframework.builtin.ability.commands;

import com.hypixel.hytale.server.core.command.system.CommandSender;
import com.hypixel.hytale.server.core.command.system.ParseResult;
import com.hypixel.hytale.server.core.command.system.arguments.types.SingleArgumentType;
import com.hypixel.hytale.server.core.command.system.suggestion.SuggestionResult;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Collection;
import java.util.List;
import java.util.function.Supplier;

/**
 * A string argument whose tab-completion supplier is evaluated at suggest time, so hot-reloaded
 * assets show up. Use via {@code withSuggestionOverride(...)} or directly as an arg type.
 */
public class SuggestArgType extends SingleArgumentType<String>
{
    private final Supplier<? extends Collection<String>> suggestions;

    public SuggestArgType(String name, String usage, Supplier<? extends Collection<String>> suggestions)
    {
        super(name, usage);
        this.suggestions = suggestions;
    }

    public static SuggestArgType of(String name, String usage, String... options)
    {
        List<String> fixed = List.of(options);
        return new SuggestArgType(name, usage, () -> fixed);
    }

    @Nullable
    @Override
    public String parse(@Nonnull String input, @Nonnull ParseResult parseResult) {
        return input;
    }

    @Override
    public void suggest(@Nonnull CommandSender sender, @Nonnull String textAlreadyEntered,
                        int numParametersTyped, @Nonnull SuggestionResult result)
    {
        for (String suggestion : this.suggestions.get())
            result.suggest(suggestion);
    }
}
