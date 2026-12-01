package me.antir.abilityframework.builtin.forge.data;

import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.math.shape.Box;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.asset.type.item.config.Item;
import com.hypixel.hytale.server.core.asset.type.model.config.Model;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.entity.component.BoundingBox;
import com.hypixel.hytale.server.core.modules.entity.component.Intangible;
import com.hypixel.hytale.server.core.modules.entity.component.ModelComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.tracker.NetworkId;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.forge.data.item.ForgeDisplayData;
import me.antir.abilityframework.builtin.itemExtension.data.ItemExtensions;
import org.joml.Vector3d;

import javax.annotation.Nullable;

/**
 * The small model entity seated on an anvil — the piece the player hammers. It is a STATIC
 * {@link ModelComponent} entity (the warp/marker recipe): a {@code ModelComponent} renders still and
 * honours the {@link TransformComponent} rotation (an {@code ItemComponent} drop would bob/spin and can't
 * re-render on swap). The {@link Model} is built directly from the item's own {@code Model}+{@code Texture}
 * paths — the entity {@code ModelAsset} map is keyed by {@code Server/Models} filenames, not by item model
 * paths, so building from the paths is the only route that works for arbitrary items.
 *
 * <p>Scale and orientation come from the displayed item's {@link ForgeDisplayData} (so the ingot and the
 * finished sword each sit their own way, tunable by reload), with the yaw taken relative to the anvil's
 * block facing. No physics/velocity (never falls); session-only. The live {@link Ref} lives on the station.
 */
public final class ForgeDisplay
{
    private ForgeDisplay() {}

    /** Spawns {@code stack}'s model seated on the anvil (facing {@code anvilYaw} radians), or null if it has no model. */
    @Nullable
    public static Ref<EntityStore> spawn(ComponentAccessor<EntityStore> accessor, Vector3d centre, ItemStack stack, float anvilYaw)
    {
        ForgeDisplayData d = ItemExtensions.get(stack, ForgeDisplayData.KEYED_CODEC);
        Model model = buildModel(stack, d != null ? d.getScale() : 1.0f);
        if (model == null) return null;

        Holder<EntityStore> holder = EntityStore.REGISTRY.newHolder();
        holder.addComponent(TransformComponent.getComponentType(), transform(centre, d, anvilYaw));
        holder.addComponent(ModelComponent.getComponentType(), new ModelComponent(model));
        holder.addComponent(BoundingBox.getComponentType(), new BoundingBox(model.getBoundingBox()));
        holder.addComponent(NetworkId.getComponentType(), new NetworkId(accessor.getExternalData().takeNextNetworkId()));
        holder.ensureComponent(UUIDComponent.getComponentType());
        holder.ensureComponent(Intangible.getComponentType());                          // no collision; no physics => never falls
        holder.ensureComponent(EntityStore.REGISTRY.getNonSerializedComponentType());   // session-only, never saved
        return accessor.addEntity(holder, AddReason.SPAWN);
    }

    /** Swaps the seated piece to a new item (e.g. ingot → forged sword), re-applying its own scale/orientation. */
    public static void swap(ComponentAccessor<EntityStore> accessor, @Nullable Ref<EntityStore> ref,
                            Vector3d centre, ItemStack stack, float anvilYaw)
    {
        if (ref == null || !ref.isValid()) return;
        ForgeDisplayData d = ItemExtensions.get(stack, ForgeDisplayData.KEYED_CODEC);
        Model model = buildModel(stack, d != null ? d.getScale() : 1.0f);
        if (model == null) return;
        accessor.putComponent(ref, ModelComponent.getComponentType(), new ModelComponent(model));  // outdated-by-default => re-renders
        accessor.putComponent(ref, BoundingBox.getComponentType(), new BoundingBox(model.getBoundingBox()));
        accessor.putComponent(ref, TransformComponent.getComponentType(), transform(centre, d, anvilYaw));
    }

    public static void despawn(CommandBuffer<EntityStore> commandBuffer, @Nullable Ref<EntityStore> ref)
    {
        if (ref != null && ref.isValid()) commandBuffer.removeEntity(ref, RemoveReason.REMOVE);
    }

    /** Position (with the item's YOffset) + rotation (anvil facing + the item's pitch/yaw/roll). */
    private static TransformComponent transform(Vector3d centre, @Nullable ForgeDisplayData d, float anvilYaw)
    {
        Vector3d pos = new Vector3d(centre);
        float pitch = 0f, yaw = anvilYaw, roll = 0f;
        if (d != null)
        {
            pos.y += d.getYOffset();
            // Horizontal nudge given in the anvil's local frame, rotated into the world so it turns with the anvil.
            double cos = Math.cos(anvilYaw), sin = Math.sin(anvilYaw);
            pos.x += d.getXOffset() * cos - d.getZOffset() * sin;
            pos.z += d.getXOffset() * sin + d.getZOffset() * cos;
            pitch = (float) Math.toRadians(d.getPitch());
            yaw += (float) Math.toRadians(d.getYaw());
            roll = (float) Math.toRadians(d.getRoll());
        }
        return new TransformComponent(pos, new Rotation3f(pitch, yaw, roll));
    }

    /** Builds a renderable model straight from the item's {@code Model}/{@code Texture} paths (no ModelAsset needed). */
    @Nullable
    private static Model buildModel(@Nullable ItemStack stack, float scale)
    {
        if (ItemStack.isEmpty(stack)) return null;
        Item item = stack.getItem();
        if (item == null) return null;
        String modelPath = item.getModel();
        if (modelPath == null || modelPath.isEmpty()) return null;

        Box box = Box.horizontallyCentered(0.6, 0.4, 0.6);
        return new Model(
            null,               // modelAssetId (client renders by path)
            scale,              // scale
            null,               // randomAttachmentIds
            null,               // attachments
            box,                // boundingBox
            modelPath,          // .blockymodel path
            item.getTexture(),  // texture path (null → toPacket falls back to <model>.png)
            null, null,         // gradientSet, gradientId
            0f, 0f, 0f, 0f,     // eyeHeight, crouch, sitting, sleeping offsets
            null,               // animationSetMap
            null,               // camera
            null,               // light
            null,               // particles
            null,               // trails
            null,               // blockCollisionEffects
            null,               // physicsValues
            null,               // detailBoxes
            null,               // phobia
            null                // phobiaModelAssetId
        );
    }
}
