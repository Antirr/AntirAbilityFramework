package me.antir.abilityframework.builtin.ability3.component.Marker;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.systems.WaterWalkSystem;

/**
 * PROTOTYPE marker: while an entity carries this, {@link WaterWalkSystem} keeps a small moving platform
 * of solid {@link #surfaceBlockId} blocks under its feet at the water surface, so it truly WALKS on water
 * (real walk physics + walk animation — the client stands on a genuine solid) instead of swimming. The
 * blocks are placed only over fluid, and restored to air as the entity moves off / the effect expires, so
 * the water is never permanently changed. Not serialized.
 *
 * <p>Point {@link #surfaceBlockId} at a water-textured solid to make the platform look like the water
 * itself; the default is plain ice.
 */
public final class WaterWalk implements Component<EntityStore>
{
    /** Remaining lifetime in seconds; the driver system restores the platform and removes the marker at &lt;= 0. */
    public float secondsRemaining;
    /** Palette id of the solid block laid under the feet (resolved by the action). */
    public int surfaceBlockId;
    /** Resolved type for the surface block (kept so the driver doesn't re-look-it-up each tick). */
    public transient BlockType surfaceType;

    /** Runtime: packed cells we've placed a surface block into, so they can be restored to air. */
    public transient LongOpenHashSet placed = new LongOpenHashSet();
    /** Runtime: for each placed cell, the fluid it displaced packed as {@code (id << 4) | level}, to restore. */
    public transient Long2IntOpenHashMap placedFluid = new Long2IntOpenHashMap();
    /** Runtime: whether the current over-water episode has logged its debug line. */
    public transient boolean debugLogged;
    /** Runtime: last tick's position, to derive actual (client) movement for predictive placement. */
    public transient double lastX;
    public transient double lastZ;
    public transient boolean hasLast;

    public WaterWalk() {}

    public static ComponentType<EntityStore, WaterWalk> getComponentType() {
        return AbilitiesModule.waterWalkType();
    }

    @Override
    public Component<EntityStore> clone()
    {
        WaterWalk c = new WaterWalk();
        c.secondsRemaining = this.secondsRemaining;
        c.surfaceBlockId = this.surfaceBlockId;
        c.surfaceType = this.surfaceType;
        // Runtime platform state is not shared across clones — a fresh entity starts with none placed.
        return c;
    }
}
