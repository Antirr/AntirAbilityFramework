package me.antir.abilityframework.builtin.titles.nameplate.hologram;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Marks an invisible entity that carries one line of another entity's nameplate.
 *
 * <p>Holds a reference back to the owner so the line can be cleaned up when the owner disappears,
 * and so a tick system can tell which player a stray hologram belongs to.
 *
 * <p>Deliberately has no codec: holograms are transient display objects that must never be written
 * to disk. They are spawned alongside {@code NonSerialized} and rebuilt from scratch after a
 * restart.
 */
public class NameplateHologramComponent implements Component<EntityStore>
{
    private static ComponentType<EntityStore, NameplateHologramComponent> type;

    @Nullable
    private Ref<EntityStore> ownerRef;

    /** Position in the owner's line stack; {@code 0} is the topmost line. */
    private int lineIndex;

    public NameplateHologramComponent() {}

    public NameplateHologramComponent(@Nonnull Ref<EntityStore> ownerRef, int lineIndex)
    {
        this.ownerRef = ownerRef;
        this.lineIndex = lineIndex;
    }

    public NameplateHologramComponent(@Nonnull NameplateHologramComponent other)
    {
        this.ownerRef = other.ownerRef;
        this.lineIndex = other.lineIndex;
    }

    @Nullable
    public Ref<EntityStore> getOwnerRef() {
        return ownerRef;
    }

    public int getLineIndex() {
        return lineIndex;
    }

    @Nonnull
    @Override
    public Component<EntityStore> clone() {
        return new NameplateHologramComponent(this);
    }

    public static ComponentType<EntityStore, NameplateHologramComponent> getComponentType() {
        return type;
    }

    public static void setComponentType(@Nonnull ComponentType<EntityStore, NameplateHologramComponent> componentType) {
        type = componentType;
    }
}
