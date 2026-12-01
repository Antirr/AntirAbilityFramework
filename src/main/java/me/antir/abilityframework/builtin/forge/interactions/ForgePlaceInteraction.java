package me.antir.abilityframework.builtin.forge.interactions;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.SimpleInstantInteraction;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.world.BlockOps;
import me.antir.abilityframework.builtin.forge.components.ForgeStationRegistry;
import me.antir.abilityframework.builtin.forge.data.DeliverMode;
import me.antir.abilityframework.builtin.forge.data.ForgeDisplay;
import me.antir.abilityframework.builtin.forge.data.ForgeRecipes;
import me.antir.abilityframework.builtin.forge.data.ForgeVerbs;
import me.antir.abilityframework.builtin.forge.data.item.ForgeProgress;
import me.antir.abilityframework.builtin.itemExtension.data.ItemExtensions;
import org.joml.Vector3i;

/**
 * Ingot {@code Use} (F) verb: seat the held ingot on the aimed anvil as a display entity oriented to the
 * placer, and register a session station keyed by the anvil's position. The seated piece is the
 * {@link ForgeDisplay} entity (its model is what the player then hammers).
 */
public final class ForgePlaceInteraction extends SimpleInstantInteraction
{
    public static final BuilderCodec<ForgePlaceInteraction> CODEC = BuilderCodec.builder(
        ForgePlaceInteraction.class, ForgePlaceInteraction::new, SimpleInstantInteraction.CODEC).build();

    public ForgePlaceInteraction() {}

    @Override
    protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldownHandler)
    {
        Ref<EntityStore> player = context.getEntity();
        CommandBuffer<EntityStore> cb = context.getCommandBuffer();
        if (player == null || !player.isValid() || cb == null) return;

        Store<EntityStore> store = cb.getStore();
        World world = store.getExternalData().getWorld();
        PlayerRef playerRef = cb.getComponent(player, PlayerRef.getComponentType());
        ForgeStationRegistry registry = store.getResource(ForgeStationRegistry.getResourceType());

        Vector3i anvil = ForgeVerbs.aimedBlock(player, cb);
        if (anvil == null) return;
        long key = ForgeStationRegistry.key(anvil);
        if (registry.get(key) != null)
        {
            ForgeVerbs.send(playerRef, "There's already a piece on this anvil.");
            return;
        }

        // Any item carrying ForgeProgress can be seated (the stock ingot, or a host plugin's own piece).
        ForgeVerbs.Held held = ForgeVerbs.held(cb, player);
        if (held == null || ItemStack.isEmpty(held.stack())) return;
        ForgeProgress progress = ItemExtensions.get(held.stack(), ForgeProgress.KEYED_CODEC);
        if (progress == null) return;

        BlockType anvilType = BlockType.getAssetMap().getAsset(new BlockOps(world).blockId(anvil.x, anvil.y, anvil.z));
        if (anvilType == null || !ForgeVerbs.isAnvil(anvilType.getId()))
        {
            ForgeVerbs.send(playerRef, "Aim at an anvil to seat the piece.");
            return;
        }

        String rawItemId = held.stack().getItemId();
        String recipe = progress.getRecipe();
        int hits = progress.getHits();
        boolean fixedTotal = progress.getTotal() > 0;       // a host-pinned hit count overrides the hammer
        int total = fixedTotal ? progress.getTotal() : ForgeRecipes.DEFAULT_HITS;

        // Hand-seated pieces use the classic flow: hammer, then collect (F) the reward off the anvil.
        ForgeStationRegistry.Slot slot = registry.seed(key, recipe, anvil, hits, total,
            rawItemId, progress.getFinalItemId(), progress.getQuality(), fixedTotal, false, DeliverMode.GIVE);
        float anvilYaw = ForgeVerbs.anvilYaw(world, anvil);
        Ref<EntityStore> display = ForgeDisplay.spawn(cb, slot.ingotCentre(), ForgeRecipes.stageStack(slot), anvilYaw);
        slot.setDisplay(display);

        ForgeVerbs.consumeOne(held);
        ForgeVerbs.send(playerRef, ForgeRecipes.isComplete(hits, total)
            ? "Seated a finished piece — right-click / F with the hammer to collect it."
            : "Seated the piece — left-click it with the hammer to forge.");
    }
}
