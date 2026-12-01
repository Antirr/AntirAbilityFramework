package me.antir.abilityframework.builtin.ability.interactions;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.entities.player.hud.CustomUIHud;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.SimpleInstantInteraction;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.api.Huds;

/**
 * Shows, hides or toggles a readout on the user's screen from an item: the item-side twin of the
 * {@code Hud} verb, for readouts earned by holding an object rather than by an ability.
 *
 * <pre>
 * { "Type": "SetHud", "Hud": "Compass" }
 * { "Type": "SetHud", "Hud": "Compass", "Remove": true }
 * { "Type": "SetHud", "Hud": "Compass", "Toggle": true }
 * </pre>
 *
 * <p>Idempotent both ways. A non-player user is a silent no-op, not a failure, so the same
 * interaction stays usable on anything a mob might hold.
 */
public class HudInteraction extends SimpleInstantInteraction
{
    public static final BuilderCodec<HudInteraction> CODEC = BuilderCodec
        .builder(HudInteraction.class, HudInteraction::new, SimpleInstantInteraction.CODEC)
        .append(new KeyedCodec<>("Hud", Codec.STRING, true),
            (i, v) -> i.hud = v != null ? v : "", i -> i.hud)
        .documentation("The registered HUD name to show.").add()
        .<Boolean>append(new KeyedCodec<>("Remove", Codec.BOOLEAN),
            (i, v) -> i.remove = v != null && v, i -> i.remove)
        .documentation("Take the HUD down instead of putting it up. Default false.").add()
        .<Boolean>append(new KeyedCodec<>("Toggle", Codec.BOOLEAN),
            (i, v) -> i.toggle = v != null && v, i -> i.toggle)
        .documentation("Flip it: up if it is down, down if it is up. Overrides \"Remove\".").add()
        .build();

    private String hud = "";
    private boolean remove;
    private boolean toggle;

    @Override
    protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldownHandler)
    {
        Ref<EntityStore> entity = AbilityInteractions.user(context);
        if (entity == null || this.hud.isEmpty())
        {
            AbilityInteractions.fail(context);
            return;
        }

        CommandBuffer<EntityStore> commandBuffer = context.getCommandBuffer();

        PlayerRef playerRef = commandBuffer.getComponent(entity, PlayerRef.getComponentType());
        if (playerRef == null) return;

        Player player = playerRef.getComponent(Player.getComponentType());
        if (player == null) return;

        // Resolved late: an item asset can load before the plugin that registers the HUD it names.
        if (Huds.factory(this.hud) == null)
        {
            AbilityInteractions.fail(context);
            return;
        }

        boolean up = Huds.find(playerRef, this.hud, CustomUIHud.class) != null;
        if (this.toggle ? up : this.remove) Huds.hide(player, playerRef, this.hud);
        else Huds.ensure(player, playerRef, this.hud);
    }
}
