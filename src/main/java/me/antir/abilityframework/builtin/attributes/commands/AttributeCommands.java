package me.antir.abilityframework.builtin.attributes.commands;

import com.hypixel.hytale.server.core.command.system.basecommands.AbstractCommandCollection;

/**
 * Root command for AntirAttributes admin operations.
 * Usage: /attribute entity <sub-command> or /attribute player <sub-command>
 *
 * Note: Cannot hook into /antir (defined in AntirTitles which has a one-way
 * optional dependency on this module). Wire into AntirCommands from AntirTitles
 * if a unified root is desired.
 */
public class AttributeCommands extends AbstractCommandCollection
{
    public AttributeCommands()
    {
        super("attribute", "Attribute admin commands");
        this.addAliases("attr");
        this.addSubCommand(new EntityAttributeCommands());
        this.addSubCommand(new PlayerAttributeCommands());
        this.addSubCommand(new AttributeBenchCommand());
    }
}
