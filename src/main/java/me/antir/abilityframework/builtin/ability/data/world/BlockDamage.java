package me.antir.abilityframework.builtin.ability.data.world;

import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockGathering;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.SoftBlockDropType;
import com.hypixel.hytale.server.core.modules.blockhealth.BlockHealth;
import com.hypixel.hytale.server.core.modules.blockhealth.BlockHealthModule;
import com.hypixel.hytale.server.core.modules.blockhealth.BlockHealthSection;
import com.hypixel.hytale.server.core.modules.interaction.BlockHarvestUtils;
import com.hypixel.hytale.server.core.modules.time.TimeResource;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;

import org.joml.Vector3i;

import javax.annotation.Nullable;
import java.time.Instant;

/**
 * Damages blocks through the engine's {@code BlockHealthSection} (per-section health fraction, crack
 * overlay, persistence, regeneration after five seconds without a hit) instead of deleting them.
 *
 * <ul>
 * <li>Health is 0..1 whatever the material; {@code Damage} uses the same units. Hardness is not
 *     considered.</li>
 * <li>Soft blocks (gathering {@code Soft} entry: grass, flowers, crops) are cut in one hit through the
 *     engine, as its own mining path does; see {@link #cut}.</li>
 * <li>Falloff is computed per position from origin, radius and the engine's curve
 *     {@code 1 - (d/r)^curve}, not carried as a parallel array.</li>
 * </ul>
 */
public final class BlockDamage
{
    /** A curve of zero or less means no falloff. */
    public static final float FLAT = 0.0f;

    private BlockDamage() {}

    /**
     * {@code 1 - (d/r)^curve}: 1 is linear, above 1 holds strength further out, below 1 drops off
     * immediately.
     */
    public static float scale(double distance, double radius, float curve)
    {
        if (curve <= FLAT || radius <= 0.0) return 1.0f;
        if (distance >= radius) return 0.0f;
        return 1.0f - (float) Math.pow(distance / radius, curve);
    }

    /**
     * Damages every packed position and clears the ones that die, one deferred closure per chunk
     * (death is only known after the hit lands, so both happen together).
     *
     * <p>{@code packed} must be grouped by chunk ({@link Blocks#pack} plus a numeric sort).
     *
     * @param amount health one hit takes, before falloff
     * @param radius the shape's outer radius; 0 disables falloff whatever the curve says
     * @param curve  the falloff exponent, or {@link #FLAT}
     * @return how many positions were queued
     */
    public static int damageAll(@Nullable World world, long[] packed, int count, int settings,
                                float amount, double originX, double originY, double originZ,
                                double radius, float curve)
    {
        if (world == null || packed == null || count <= 0 || amount <= 0.0f) return 0;

        int written = 0;
        int start = 0;

        while (start < count)
        {
            long key = Blocks.chunkKey(packed[start]);

            int end = start + 1;
            while (end < count && Blocks.chunkKey(packed[end]) == key) end++;

            written += run(world, packed, start, end, settings, amount,
                originX, originY, originZ, radius, curve);
            start = end;
        }
        return written;
    }

    /** One chunk: one lookup, one deferred closure. */
    private static int run(World world, long[] packed, int from, int to, int settings, float amount,
                           double originX, double originY, double originZ, double radius, float curve)
    {
        int atX = Blocks.unpackX(packed[from]);
        int atZ = Blocks.unpackZ(packed[from]);

        BlockColumn column = Blocks.columnAt(world, atX, atZ);
        if (column == null) return 0;

        // Column corner; the packing holds the low five bits of each horizontal axis.
        int baseX = atX & ~31;
        int baseZ = atZ & ~31;
        // Copied: the caller may reuse the scratch array before the world thread runs.
        long[] run = java.util.Arrays.copyOfRange(packed, from, to);

        world.execute(() ->
        {
            ComponentType<ChunkStore, BlockHealthSection> healthType = healthType();
            int air = Blocks.air();
            // Never null: see Blocks.assetFor.
            BlockType airType = BlockType.getAssetMap() != null
                ? BlockType.getAssetMap().getAsset(air) : null;
            if (airType == null) airType = BlockType.EMPTY;

            Instant now = healthType != null ? now(world) : null;
            // The origin may be NaN when the source stated none.
            boolean fading = curve > FLAT && radius > 0.0;
            // Only deaths change the palette, so only they mark sections.
            TouchedSections sections = new TouchedSections();

            for (long position : run)
            {
                int x = baseX | (int) (position >> 19 & 31);
                int z = baseZ | (int) (position >> 14 & 31);
                int y = Blocks.unpackY(position);

                // Decided first: a position past the rim must not be touched at all (no regen-timer
                // reset, no grass cut).
                float hit = fading
                    ? amount * scale(distance(x, y, z, originX, originY, originZ), radius, curve)
                    : amount;
                if (hit <= 0.0f) continue;

                // Soft blocks are cut before the health module sees them.
                if (cut(world, column, x, y, z, settings))
                {
                    sections.mark(y);
                    continue;
                }

                // Per position: health lives on the section (cached lookup).
                BlockHealthSection health = now == null ? null : column.component(y, healthType);

                boolean dead;
                if (health == null)
                {
                    // No health module or section: destroy rather than do nothing.
                    dead = true;
                }
                else
                {
                    // The entry clears itself once health leaves the damaged band.
                    float left = health.damage(x, y, z, hit, now);

                    // The engine's fragile rule: an already-weakened position breaks on the next hit.
                    dead = BlockHealth.isDestroyed(left) || health.isFragile(x, y, z);
                }

                if (dead)
                {
                    Blocks.write(column, x, y, z, air, airType, 0, 0, settings);
                    sections.mark(y);
                }
            }
            sections.refresh(column);
        });
        return run.length;
    }

    /**
     * Cuts a soft block in one hit as the engine's mining path does (flat 1.0, tool ignored), or returns
     * false for blocks to crack instead. Without this, fractional damage treats grass like granite and
     * it regenerates between combo hits.
     *
     * <ul>
     * <li>Broken through {@code BlockHarvestUtils} (not an air write) so the {@code Soft} entry's drop,
     *     sound and particles happen; the caller's settings still gate them.</li>
     * <li>No caster: a null ref fires {@code EnvironmentBreakBlockEvent} and keeps drops (the engine
     *     suppresses them for creative breakers).</li>
     * </ul>
     */
    private static boolean cut(World world, BlockColumn column, int x, int y, int z, int settings)
    {
        Ref<ChunkStore> section = column.section(y);
        if (section == null || BlockType.getAssetMap() == null) return false;

        BlockSection blocks = column.blocks(y);
        if (blocks == null) return false;

        BlockType type = BlockType.getAssetMap().getAsset(blocks.get(x, y, z));
        BlockGathering gathering = type != null ? type.getGathering() : null;
        if (gathering == null || !gathering.isSoft()) return false;

        SoftBlockDropType soft = gathering.getSoft();
        // Quantity 1: shorter overloads pass 0, which drops nothing.
        BlockHarvestUtils.performBlockBreak(new Vector3i(x, y, z), type, null, 1,
            soft.getItemId(), soft.getDropListId(), settings, null, section,
            world.getEntityStore().getStore(), world.getChunkStore().getStore());
        return true;
    }

    private static double distance(int x, int y, int z, double ox, double oy, double oz)
    {
        double dx = x + 0.5 - ox;
        double dy = y + 0.5 - oy;
        double dz = z + 0.5 - oz;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    @Nullable
    private static ComponentType<ChunkStore, BlockHealthSection> healthType()
    {
        BlockHealthModule module = BlockHealthModule.get();
        return module != null ? module.getBlockHealthSectionComponentType() : null;
    }

    /** The entity store's clock, which is the one the health module reads for regeneration. */
    @Nullable
    private static Instant now(World world)
    {
        TimeResource time = world.getEntityStore().getStore().getResource(TimeResource.getResourceType());
        return time != null ? time.getNow() : null;
    }
}
