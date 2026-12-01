package me.antir.abilityframework.builtin.ability.interactions;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.entities.player.pages.CustomUIPage;
import com.hypixel.hytale.server.core.entity.entities.player.pages.PageManager;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.SimpleInstantInteraction;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.util.PageUtil;

/**
 * Opens or closes a custom UI page from an item.
 *
 * <pre>
 * { "Type": "OpenPage", "Page": "Techniques" }
 * { "Type": "OpenPage", "Page": "Wardrobe", "Replace": true }
 * { "Type": "ClosePage" }
 * </pre>
 *
 * <p>The engine's {@code OpenCustomUI} reaches the same pages and should be used when the page needs
 * the interaction's context (hit block, swung item). This one can also close a page and replace one
 * already up. A page already up is left alone unless {@code Replace} is set.
 */
public class PageInteraction extends SimpleInstantInteraction
{
    public static final BuilderCodec<PageInteraction> CODEC = BuilderCodec
        .builder(PageInteraction.class, PageInteraction::new, SimpleInstantInteraction.CODEC)
        .append(new KeyedCodec<>("Page", Codec.STRING),
            (i, v) -> i.page = v != null ? v : "", i -> i.page)
        .documentation("The registered page name to open. Omit on the closing spelling.").add()
        .<Boolean>append(new KeyedCodec<>("Replace", Codec.BOOLEAN),
            (i, v) -> i.replace = v != null && v, i -> i.replace)
        .documentation("Dismiss a page already up rather than leaving it alone. Default false.").add()
        .<Boolean>append(new KeyedCodec<>("Close", Codec.BOOLEAN),
            (i, v) -> i.close = v != null && v, i -> i.close)
        .documentation("Dismiss whatever page is up and open nothing. Implied by the \"ClosePage\" spelling.").add()
        .build();

    private String page = "";
    private boolean replace;
    private boolean close;

    @Override
    protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldownHandler)
    {
        Ref<EntityStore> entity = AbilityInteractions.user(context);
        if (entity == null)
        {
            AbilityInteractions.fail(context);
            return;
        }

        CommandBuffer<EntityStore> commandBuffer = context.getCommandBuffer();

        PlayerRef playerRef = commandBuffer.getComponent(entity, PlayerRef.getComponentType());
        Player player = playerRef != null ? playerRef.getComponent(Player.getComponentType()) : null;
        // Silent no-op on a non-player, so a shared interaction stays usable on NPCs.
        if (player == null) return;

        PageManager pages = player.getPageManager();

        if (this.close || this.page.isEmpty())
        {
            // Through PageUtil, never setPage alone (see its note on the missing client acknowledgement).
            PageUtil.closeCustomPage(pages, entity, commandBuffer.getStore());
            return;
        }

        AbilityVocabulary.PageOpener opener = AbilityVocabulary.page(this.page);
        if (opener == null)
        {
            AbilityInteractions.fail(context);
            AbilityInteractions.tell(commandBuffer, entity, "No page called " + this.page + ".");
            return;
        }

        if (!this.replace && pages.getCustomPage() != null) return;

        CustomUIPage built = opener.create(entity, commandBuffer.getStore(), playerRef);
        if (built == null) return;

        pages.openCustomPage(entity, commandBuffer.getStore(), built);
    }
}
