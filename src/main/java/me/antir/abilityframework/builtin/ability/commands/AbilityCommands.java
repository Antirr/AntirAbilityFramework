package me.antir.abilityframework.builtin.ability.commands;

import com.hypixel.hytale.server.core.command.system.basecommands.AbstractCommandCollection;

/** {@code /ability}: the framework's commands, declared in per-area holder classes. */
public class AbilityCommands extends AbstractCommandCollection
{
    public AbilityCommands()
    {
        super("ability", "Ability framework commands");
        this.addSubCommand(new StorageCommands.LearnCommand());
        this.addSubCommand(new StorageCommands.UnlearnCommand());
        this.addSubCommand(new StorageCommands.StorageListCommand());
        this.addSubCommand(new StorageCommands.XpCommand());
        this.addSubCommand(new StorageCommands.LevelCommand());
        this.addSubCommand(new StorageCommands.LockedCommand());
        this.addSubCommand(new LoadoutCommands.EquipCommand());
        this.addSubCommand(new LoadoutCommands.UnequipCommand());
        this.addSubCommand(new LoadoutCommands.LoadoutListCommand());
        this.addSubCommand(new CastCommands.CastCommand());
        this.addSubCommand(new CastCommands.ReleaseCommand());
        this.addSubCommand(new ModCommands.AugmentCommand());
        this.addSubCommand(new ModCommands.UnaugmentCommand());
        this.addSubCommand(new ModCommands.ModListCommand());
        this.addSubCommand(new AnimCommands.Inspect());
        this.addSubCommand(new AnimCommands.Send());
        this.addSubCommand(new AnimCommands.Debug());
        this.addSubCommand(new DebugCommands.Debug());
        this.addSubCommand(new ConstructCommands.SpawnCommand());
        this.addSubCommand(new ConstructCommands.ListCommand());
        this.addSubCommand(new ConstructCommands.ClearCommand());
        this.addSubCommand(new ChargeCommands.ChargeCommand());
        this.addSubCommand(new MarkerCommands.MarkCommand());
        this.addSubCommand(new MarkerCommands.UnmarkCommand());
        this.addSubCommand(new MarkerCommands.MarksCommand());
    }
}
