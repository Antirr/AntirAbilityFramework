package me.antir.abilityframework.commands;

import com.hypixel.hytale.server.core.command.system.basecommands.AbstractCommandCollection;
import me.antir.abilityframework.builtin.titles.commands.TitleCommands;

/**
 * Root command for all Antir RPG Framework modules.
 * Usage: /antir title <sub-command>
 *
 * AntirAttributes registers its own sub-commands here via the same
 * root name once its command support is added.
 */
public class AntirCommands extends AbstractCommandCollection
{
    public AntirCommands()
    {
        super("antir", "Antir RPG Framework Commands");
        this.addSubCommand(new TitleCommands());
    }
}
