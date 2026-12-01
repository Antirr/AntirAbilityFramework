package me.antir.abilityframework.builtin.forge.data;

import com.hypixel.hytale.server.core.inventory.ItemStack;
import me.antir.abilityframework.builtin.forge.components.ForgeStationRegistry;
import me.antir.abilityframework.builtin.forge.data.item.ForgeProgress;
import me.antir.abilityframework.builtin.forge.data.item.HammerData;

/**
 * Prototype forging config. The number of hammer strikes to finish a piece ({@code total}) is NOT a
 * global constant — it comes from the hammer's {@link HammerData} extension (so different hammer tiers
 * forge faster), refreshed onto the station on each strike. The seated piece is a display ENTITY
 * (see {@link ForgeDisplay}) whose model swaps from the raw ingot to the finished item; its
 * {@link BoundingBox} is what the hammer strikes.
 *
 * <p>Station identity is tracked by the anvil's world position (see {@link ForgeStationRegistry}).
 */
public final class ForgeRecipes
{
    /** The anvil workstation block (placed normally); the piece is seated one block above it. */
    public static final String ANVIL_BLOCK_ID = "AAF_ForgeAnvil";
    /** The material item the player uses on the anvil to start a forge; carries {@link ForgeProgress}. */
    public static final String INGOT_ITEM_ID = "AAF_ForgeIngot";
    /** The basic hammer item id (the /aaf forge kit hands this out). Tiers are recognised by {@link HammerData}, not id. */
    public static final String HAMMER_ID = "AAF_ForgeHammer";
    /** A higher tier hammer (fewer hits to finish) demonstrating {@link HammerData} tiers. */
    public static final String HAMMER_STEEL_ID = "AAF_ForgeHammer_Steel";

    public static final String DEFAULT_RECIPE = "iron_sword";

    /** Default / fallback hits-to-finish when no hammer data is present. */
    public static final int DEFAULT_HITS = 6;
    /** Floor for how few hits a piece can take, however buffed. */
    public static final int MIN_HITS = 3;

    private static final String FINISHED_ITEM = "Weapon_Sword_Iron";

    // ---- Display tuning ---------------------------------------------------------------------------
    /** Base vertical lift of the seated model above the anvil's top face (per-item {@code YOffset} adds to this). */
    public static final float INGOT_Y_OFFSET = 0.05f;

    private ForgeRecipes()
    {
    }

    public static boolean isComplete(int hits, int total)
    {
        return total > 0 && hits >= total;
    }

    /** The item whose model the seated display should show for a slot (its raw item, or the finished piece). */
    public static ItemStack stageStack(ForgeStationRegistry.Slot slot)
    {
        return isComplete(slot.hits(), slot.total())
            ? new ItemStack(finishedItem(slot.recipe(), slot.finalItemId()), 1)
            : new ItemStack(rawItem(slot), 1);
    }

    /** Hits-to-finish a hammer should carry at a given Blacksmithing level (Lv1=6 … Lv4+=3). */
    public static int hitsForLevel(int level)
    {
        return Math.max(MIN_HITS, DEFAULT_HITS - Math.max(0, level - 1));
    }

    /** The item shown for the unfinished stage — the seated item id, falling back to the stock ingot. */
    public static String rawItem(ForgeStationRegistry.Slot slot)
    {
        String raw = slot.rawItemId();
        return raw == null || raw.isEmpty() ? INGOT_ITEM_ID : raw;
    }

    /** The item id produced when a station is collected complete — a host-set final item, else the default. */
    public static String finishedItem(String recipe, String finalItemId)
    {
        return finalItemId == null || finalItemId.isEmpty() ? FINISHED_ITEM : finalItemId;
    }
}
