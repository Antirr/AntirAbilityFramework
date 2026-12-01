package me.antir.abilityframework.builtin.forge.data.item;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.server.core.Message;
import me.antir.abilityframework.builtin.forge.data.ForgeRecipes;
import me.antir.abilityframework.builtin.forge.systems.HammerDropResetSystem;
import me.antir.abilityframework.builtin.itemExtension.data.IItemExtension;

import javax.annotation.Nonnull;

/**
 * Per-stack hammer data — the number of strikes this hammer needs to finish an ingot. Authored as the
 * item's default (different hammer tiers ship different values), and buffed onto the specific stacks in a
 * player's inventory by the ability-side HammerBuffSystem bridge as their Blacksmithing skill levels up.
 * Dropping the hammer strips the per-stack override so it reverts to the authored default
 * ({@link HammerDropResetSystem}) — the personal buff doesn't travel with a traded/dropped hammer.
 */
public final class HammerData implements IItemExtension
{
    public static final BuilderCodec<HammerData> CODEC;
    public static final KeyedCodec<HammerData> KEYED_CODEC;

    private static final String LABEL_COLOR = "#C0C0C0";

    private int hitsToFinish = ForgeRecipes.DEFAULT_HITS;
    private boolean flattens = false;

    public HammerData()
    {
    }

    public HammerData(int hitsToFinish)
    {
        this.hitsToFinish = Math.max(ForgeRecipes.MIN_HITS, hitsToFinish);
    }

    public int getHitsToFinish()
    {
        return hitsToFinish;
    }

    /**
     * Whether this hammer flattens a heated piece into a plate instead of shaping it into an ingot. Purely a
     * classification flag the host's forge resolver reads at completion (the core forge is output-agnostic);
     * a normal hammer leaves it {@code false}.
     */
    public boolean isFlattening() { return flattens; }

    @Nonnull
    @Override
    public Message transformName(@Nonnull Message original)
    {
        return original;
    }

    @Nonnull
    @Override
    public Message transformDescription(@Nonnull Message description)
    {
        return Message.join(description, Message.raw("\nForges an ingot in " + hitsToFinish + " strikes").color(LABEL_COLOR));
    }

    static
    {
        CODEC = BuilderCodec.builder(HammerData.class, HammerData::new)
            .append(new KeyedCodec<>("HitsToFinish", Codec.INTEGER, false),
                    (e, v) -> e.hitsToFinish = v != null ? Math.max(ForgeRecipes.MIN_HITS, v) : ForgeRecipes.DEFAULT_HITS,
                    e -> e.hitsToFinish).add()
            .append(new KeyedCodec<>("Flattens", Codec.BOOLEAN, false),
                    (e, v) -> e.flattens = v != null && v, e -> e.flattens).add()
            .build();
        KEYED_CODEC = new KeyedCodec<>("Hammer", CODEC);
    }
}
