package me.antir.abilityframework.builtin.ability.data.query.sources;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.math.shape.Box;
import com.hypixel.hytale.server.core.modules.entity.component.BoundingBox;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nullable;

/**
 * An entity's world-space box, which sweeps test against instead of the transform origin (at the feet,
 * so arcs would measure to shoes and big bodies would be missed). Mutable and reused per candidate.
 */
public final class Bounds
{
    /** Stand-in box for an entity with no {@link BoundingBox}. */
    public static final double DEFAULT_HALF_WIDTH = 0.4;
    public static final double DEFAULT_HEIGHT = 1.8;

    public double minX;
    public double minY;
    public double minZ;
    public double maxX;
    public double maxY;
    public double maxZ;

    /** Sets the box directly (test seam: {@link #of} needs a started entity module). */
    public Bounds set(double minX, double minY, double minZ, double maxX, double maxY, double maxZ)
    {
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        this.maxX = maxX;
        this.maxY = maxY;
        this.maxZ = maxZ;
        return this;
    }

    public Bounds standing(double x, double y, double z, double halfWidth, double height) {
        return set(x - halfWidth, y, z - halfWidth, x + halfWidth, y + height, z + halfWidth);
    }

    /** @return false when the entity has no transform (skip the candidate) */
    public boolean of(ComponentAccessor<EntityStore> store, @Nullable Ref<EntityStore> entity)
    {
        if (entity == null || !entity.isValid()) return false;

        TransformComponent transform = store.getComponent(entity, TransformComponent.getComponentType());
        if (transform == null) return false;

        double x = transform.getPosition().x;
        double y = transform.getPosition().y;
        double z = transform.getPosition().z;

        BoundingBox bounds = store.getComponent(entity, BoundingBox.getComponentType());
        if (bounds == null)
        {
            this.minX = x - DEFAULT_HALF_WIDTH;
            this.minY = y;
            this.minZ = z - DEFAULT_HALF_WIDTH;
            this.maxX = x + DEFAULT_HALF_WIDTH;
            this.maxY = y + DEFAULT_HEIGHT;
            this.maxZ = z + DEFAULT_HALF_WIDTH;
            return true;
        }

        Box box = bounds.getBoundingBox();
        this.minX = x + box.getMin().x;
        this.minY = y + box.getMin().y;
        this.minZ = z + box.getMin().z;
        this.maxX = x + box.getMax().x;
        this.maxY = y + box.getMax().y;
        this.maxZ = z + box.getMax().z;
        return true;
    }

    public double centreX() {
        return (this.minX + this.maxX) * 0.5;
    }

    public double centreY() {
        return (this.minY + this.maxY) * 0.5;
    }

    public double centreZ() {
        return (this.minZ + this.maxZ) * 0.5;
    }

    public double height() {
        return this.maxY - this.minY;
    }

    public boolean contains(double x, double y, double z)
    {
        return x >= this.minX && x <= this.maxX
            && y >= this.minY && y <= this.maxY
            && z >= this.minZ && z <= this.maxZ;
    }

    public double clampX(double x) {
        return x < this.minX ? this.minX : Math.min(x, this.maxX);
    }

    public double clampY(double y) {
        return y < this.minY ? this.minY : Math.min(y, this.maxY);
    }

    public double clampZ(double z) {
        return z < this.minZ ? this.minZ : Math.min(z, this.maxZ);
    }

    /** Squared distance to the nearest part of the box (zero inside): the range test radii use. */
    public double distanceSquaredTo(double x, double y, double z)
    {
        double dx = x - clampX(x);
        double dy = y - clampY(y);
        double dz = z - clampZ(z);
        return dx * dx + dy * dy + dz * dz;
    }
}
