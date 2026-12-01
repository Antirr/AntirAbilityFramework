package me.antir.abilityframework.builtin.ability3.interaction;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.SimpleInstantInteraction;

/**
 * Does nothing. Exists because a {@link com.hypixel.hytale.server.core.modules.interaction
 * .interaction.config.client.ChargingInteraction} only charges when its {@code Next}
 * threshold map is non-empty — the CLIENT receives those thresholds (as {@code
 * chargedNext}) and they are what make it hold the button instead of finishing the click
 * instantly; the server-only {@code highestChargeValue} never reaches it. Cast
 * interactions that do their own work on release (the ability cast) point their
 * synthetic threshold at this ({@code AAF_Noop}) so nothing extra runs.
 */
public class NoopInteraction extends SimpleInstantInteraction
{
    /** Asset id of the bundled no-op interaction (Server/Item/Interactions/AAF_Noop.json). */
    public static final String ASSET_ID = "AAF_Noop";

    public static final BuilderCodec<NoopInteraction> CODEC = BuilderCodec.builder(
            NoopInteraction.class, NoopInteraction::new, SimpleInstantInteraction.CODEC)
        .build();

    @Override
    protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldownHandler) {
    }
}
