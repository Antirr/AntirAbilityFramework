package me.antir.abilityframework.builtin.forge.components;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Resource;
import com.hypixel.hytale.component.ResourceType;
import com.hypixel.hytale.math.block.BlockUtil;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import me.antir.abilityframework.builtin.forge.ForgingModule;
import me.antir.abilityframework.builtin.forge.data.ForgeRecipes;
import me.antir.abilityframework.builtin.forge.data.DeliverMode;
import me.antir.abilityframework.builtin.forge.data.item.ForgeProgress;
import org.joml.Vector3d;
import org.joml.Vector3i;

import javax.annotation.Nullable;

/**
 * Per-world, session-only map of active forge stations, keyed by the packed world position of the
 * <em>anvil</em> block ({@link ForgeStationRegistry#key}). Each station owns a display {@link Ref} — the small
 * model entity seated on the anvil that the player actually hammers (its {@code BoundingBox} is the hit
 * target). This is the authoritative hit count while forging; on collect it is baked back onto the
 * returned item's {@link ForgeProgress}. Not persisted — a station resets on server restart (prototype scope).
 */
public final class ForgeStationRegistry implements Resource<EntityStore>
{
    /** Mutable state for one forging station. */
    public static final class Slot
    {
        private final String recipe;
        private final Vector3i anvilPos;
        private final String rawItemId;
        private final String finalItemId;
        private final int quality;
        private final boolean fixedTotal;
        private final boolean autoDeliver;
        private final DeliverMode deliver;
        private int hits;
        private int total;
        @Nullable private Ref<EntityStore> display;

        Slot(String recipe, Vector3i anvilPos, int hits, int total,
             String rawItemId, String finalItemId, int quality, boolean fixedTotal,
             boolean autoDeliver, DeliverMode deliver)
        {
            this.recipe = recipe;
            this.anvilPos = new Vector3i(anvilPos);
            this.hits = hits;
            this.total = total;
            this.rawItemId = rawItemId;
            this.finalItemId = finalItemId;
            this.quality = Math.max(0, quality);
            this.fixedTotal = fixedTotal;
            this.autoDeliver = autoDeliver;
            this.deliver = deliver != null ? deliver : DeliverMode.GIVE;
        }

        public String recipe() { return recipe; }

        public int hits() { return hits; }

        public int total() { return total; }

        public Vector3i anvilPos() { return anvilPos; }

        /** The item id that was seated (its model is shown for the unfinished stage; returned on collect-early). */
        public String rawItemId() { return rawItemId; }

        /** The item this piece forges into (empty ⇒ recipe default). */
        public String finalItemId() { return finalItemId; }

        /** Quality-tier rank to stamp on the finished item (host-defined; 0 = none). */
        public int quality() { return quality; }

        /** When true the hit count is pinned by the seated piece and NOT overwritten by the hammer tier. */
        public boolean fixedTotal() { return fixedTotal; }

        /** When true the piece is delivered on the finishing strike itself (no separate collect verb). */
        public boolean autoDeliver() { return autoDeliver; }

        /** Where the finished yield goes (give to the player vs drop on top of the station block). */
        public DeliverMode deliver() { return deliver; }

        /** World-space centre of the seated piece (one block above the anvil) — clang FX + model origin. */
        public Vector3d ingotCentre()
        {
            return new Vector3d(anvilPos.x + 0.5, anvilPos.y + 1.0 + ForgeRecipes.INGOT_Y_OFFSET, anvilPos.z + 0.5);
        }

        @Nullable
        public Ref<EntityStore> display() { return display; }

        public void setDisplay(@Nullable Ref<EntityStore> display) { this.display = display; }

        public void setTotal(int total) { this.total = total; }

        public void addHit() { hits++; }
    }

    private final Long2ObjectMap<Slot> slots = new Long2ObjectOpenHashMap<>();

    public static ResourceType<EntityStore, ForgeStationRegistry> getResourceType() {
        return ForgingModule.getForgeStationsResourceType();
    }

    /**
     * Packs a block position into this map's key. {@link BlockUtil} no longer carries a {@code Vector3i}
     * overload (and the class is deprecated wholesale), but its int packing is still what the engine uses
     * for block-keyed maps — so the deprecation is confined to this one method.
     */
    @SuppressWarnings("deprecation")
    public static long key(Vector3i blockPos)
    {
        return BlockUtil.pack(blockPos.x, blockPos.y, blockPos.z);
    }

    @Nullable
    public Slot get(long key)
    {
        return slots.get(key);
    }

    public Slot seed(long key, String recipe, Vector3i anvilPos, int hits, int total,
                     String rawItemId, String finalItemId, int quality, boolean fixedTotal,
                     boolean autoDeliver, DeliverMode deliver)
    {
        Slot slot = new Slot(recipe, anvilPos, hits, total, rawItemId, finalItemId, quality, fixedTotal,
            autoDeliver, deliver);
        slots.put(key, slot);
        return slot;
    }

    public void remove(long key)
    {
        slots.remove(key);
    }

    @Override
    public Resource<EntityStore> clone()
    {
        // Session-only, per-world state (mirrors BenchState): a clone starts empty.
        return new ForgeStationRegistry();
    }
}
