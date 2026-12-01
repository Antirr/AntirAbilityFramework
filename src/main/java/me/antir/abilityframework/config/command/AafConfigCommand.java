package me.antir.abilityframework.config.command;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.arguments.system.DefaultArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.config.ConfigEditing;
import me.antir.abilityframework.config.ConfigSources;
import me.antir.abilityframework.config.ui.AafConfigHubPage;
import me.antir.abilityframework.config.ui.AafConfigUi;

import javax.annotation.Nonnull;
import java.awt.Color;

/**
 * {@code /aafconfig} opens the framework's config editor.
 *
 * <p>With no argument it opens the hub, the list of subjects. {@code --category="Combat"} lands
 * directly on one of them, spelled exactly as its tile is: a category's display name IS its id, and
 * a name nobody uses opens an empty page rather than an error, which is the same answer the tile
 * would have given.
 */
public class AafConfigCommand extends AbstractPlayerCommand
{
    private final DefaultArg<String> categoryArg = this.withDefaultArg("category",
            "Category to open, as its tile spells it (default: the list of categories)",
            ArgTypes.STRING, "", "");

    public AafConfigCommand() {
        super("aafconfig", "Edit the live server config (/aafconfig [--category=\"Combat\"])");
    }

    @Override
    protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store,
                           @Nonnull Ref<EntityStore> ref, @Nonnull PlayerRef playerRef,
                           @Nonnull World world)
    {
        if (!ConfigEditing.canEditAnything(playerRef.getUuid()))
        {
            playerRef.sendMessage(Message.raw("You do not have permission to edit the server config.")
                    .color(Color.RED));
            return;
        }

        if (ConfigSources.isEmpty())
        {
            playerRef.sendMessage(Message.raw("No plugin has registered an editable config.")
                    .color(Color.ORANGE));
            return;
        }

        String category = categoryArg.get(context);
        String target = category == null || category.isBlank() || category.equalsIgnoreCase("all")
                ? null
                : category;

        AafConfigUi.open(ref, store, new AafConfigHubPage(playerRef, target));
    }
}
