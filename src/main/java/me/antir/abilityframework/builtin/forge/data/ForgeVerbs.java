package me.antir.abilityframework.builtin.forge.data;

import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.protocol.SoundCategory;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.asset.type.soundevent.config.SoundEvent;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import com.hypixel.hytale.server.core.modules.entity.item.ItemComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.ParticleUtil;
import com.hypixel.hytale.server.core.universe.world.SoundUtil;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.util.TargetUtil;
import me.antir.abilityframework.builtin.ability3.core.vfx.Vfx;
import me.antir.abilityframework.builtin.ability3.world.BlockOps;
import me.antir.abilityframework.builtin.forge.components.ForgeStationRegistry;
import me.antir.abilityframework.builtin.forge.interactions.ForgeCollectInteraction;
import me.antir.abilityframework.builtin.forge.interactions.ForgePlaceInteraction;
import me.antir.abilityframework.builtin.forge.interactions.ForgeStrikeInteraction;
import org.joml.Vector3d;
import org.joml.Vector3i;

import javax.annotation.Nullable;

/**
 * Shared plumbing for the three forge interaction verbs ({@link ForgePlaceInteraction},
 * {@link ForgeStrikeInteraction}, {@link ForgeCollectInteraction}). All three resolve the anvil the
 * player is aiming at with a fresh block raycast ({@link TargetUtil#getTargetBlock}) — a chained
 * {@code Next} step does not carry {@code context.getTargetBlock()}, and the seated display entity is
 * intangible (so invisible to entity raycasts). Stations are keyed by the anvil's world position.
 */
public final class ForgeVerbs
{
    /** How far the player can be from the anvil for a verb to register (roughly the vanilla block reach). */
    static final double REACH = 4.5;

    private static final String CLANG_SOUND = "SFX_Metal_Hit";
    private static final String CLANG_VFX = "Impact_Mace_Basic";

    /** A held hotbar item together with the container + slot it came from, so it can be consumed in place. */
    public record Held(ItemContainer inventory, short slot, @Nullable ItemStack stack) {}

    private ForgeVerbs() {}

    /** The block the player is aiming at (the anvil), or null if nothing is in reach. */
    @Nullable
    public static Vector3i aimedBlock(Ref<EntityStore> player, ComponentAccessor<EntityStore> accessor)
    {
        return TargetUtil.getTargetBlock(player, REACH, accessor);
    }

    /** The anvil's facing as a yaw in radians (from its NESW block rotation) — the base the piece aligns to. */
    public static float anvilYaw(World world, Vector3i anvilPos)
    {
        int index = new BlockOps(world).rotationIndex(anvilPos.x, anvilPos.y, anvilPos.z);
        int yawOrdinal = index & 3;   // RotationTuple packs yaw as the low component (roll*16 + pitch*4 + yaw)
        return yawOrdinal * (float) (Math.PI / 2.0);
    }

    /** The active hotbar item + its slot, or null if there's no hotbar. */
    @Nullable
    public static Held held(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> player)
    {
        InventoryComponent.Hotbar hotbar = accessor.getComponent(player, InventoryComponent.Hotbar.getComponentType());
        if (hotbar == null) return null;
        short slot = hotbar.getActiveSlot();
        ItemContainer inventory = hotbar.getInventory();
        if (inventory == null || slot < 0) return null;
        return new Held(inventory, slot, inventory.getItemStack(slot));
    }

    public static void consumeOne(@Nullable Held held)
    {
        if (held == null || ItemStack.isEmpty(held.stack())) return;
        int quantity = held.stack().getQuantity();
        held.inventory().setItemStackForSlot(held.slot(),
            quantity <= 1 ? null : held.stack().withQuantity(quantity - 1), false);
    }

    /** Metal clang + spark at the seated piece. */
    public static void clang(Store<EntityStore> store, Vector3d at)
    {
        int soundIdx = SoundEvent.getAssetMap().getIndex(CLANG_SOUND);
        SoundUtil.playSoundEvent3d(soundIdx, SoundCategory.SFX, at.x, at.y, at.z, 1.0f, 1.0f, store);
        Vfx.spawnWorld(store, null, new Vector3d(at), CLANG_VFX, 0f, 0f, 0f, 1.0f, null, 0f,
            ParticleUtil.DEFAULT_PARTICLE_DISTANCE);
    }

    public static boolean isAnvil(@Nullable String id)
    {
        return id != null && (id.equals(ForgeRecipes.ANVIL_BLOCK_ID) || id.endsWith(":" + ForgeRecipes.ANVIL_BLOCK_ID));
    }

    /**
     * The item a completed station yields: a host {@link ForgeCollectResolver} takes over if one is installed
     * and claims it (SAO's success/fail/break odds); otherwise the stock deterministic mint. Sends the
     * player-facing message as a side effect; the returned stack may be empty (e.g. a "break" with no yield).
     */
    @Nullable
    public static ItemStack completedYield(Store<EntityStore> store, Ref<EntityStore> player,
                                           @Nullable PlayerRef playerRef, ForgeStationRegistry.Slot slot)
    {
        ForgeCollectResolver resolver = ForgeContent.collectResolver();
        ForgeCollectResolver.Yield resolved = resolver != null ? resolver.resolveComplete(store, player, slot) : null;
        if (resolved != null && resolved.handled())
        {
            if (resolved.message() != null) send(playerRef, resolved.message());
            return resolved.stack();
        }
        send(playerRef, "Collected the forged piece!");
        return new ItemStack(ForgeRecipes.finishedItem(slot.recipe(), slot.finalItemId()), 1);
    }

    /** Routes a finished {@code yield} to the player (GIVE) or a pickup on top of the station (DROP). */
    public static void deliver(CommandBuffer<EntityStore> commandBuffer, Store<EntityStore> store,
                               Ref<EntityStore> player, ForgeStationRegistry.Slot slot, @Nullable ItemStack yield)
    {
        if (ItemStack.isEmpty(yield)) return;
        if (slot.deliver() == DeliverMode.DROP)
        {
            Vector3d at = slot.ingotCentre();
            Holder<EntityStore> holder = ItemComponent.generateItemDrop(commandBuffer, yield, at, new Rotation3f(), 0f, 0.05f, 0f);
            ItemComponent item = holder.getComponent(ItemComponent.getComponentType());
            if (item != null) item.setPickupDelay(0.5f);
            commandBuffer.addEntity(holder, AddReason.SPAWN);
        }
        else
        {
            InventoryComponent.getCombined(store, player, InventoryComponent.HOTBAR_FIRST).addItemStack(yield);
        }
    }

    public static void send(@Nullable PlayerRef playerRef, String message)
    {
        if (playerRef != null) playerRef.sendMessage(Message.raw(message));
    }
}
