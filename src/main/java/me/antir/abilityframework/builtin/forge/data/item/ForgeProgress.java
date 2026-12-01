package me.antir.abilityframework.builtin.forge.data.item;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.server.core.Message;
import me.antir.abilityframework.builtin.forge.data.ForgeRecipes;
import me.antir.abilityframework.builtin.itemExtension.data.IItemExtension;

import javax.annotation.Nonnull;

/**
 * Per-stack forge progress — the item IS the save state. A partially-forged piece pulled off an anvil
 * carries its recipe + hit count so it can be re-seated on any anvil and continue where it left off.
 * Authored inline on {@link ForgeRecipes#INGOT_ITEM_ID} ({@code "Extensions": { "Forge": { "Recipe": ...,
 * "Hits": 0 } }}) and re-stamped at collect time via {@code ItemExtensions.with(stack, new ForgeProgress(...))}.
 *
 * <p>The optional {@code finalItemId}/{@code quality}/{@code total} fields let a host plugin parameterise
 * the forge without touching the core: a seated piece can declare the exact item it forges into, the
 * quality tier to stamp on it, and a fixed hit count (instead of the hammer-driven default). When they are
 * left at their defaults ({@code ""}/{@code 0}/{@code 0}) the forge behaves as the stock ingot→sword flow.
 */
public final class ForgeProgress implements IItemExtension
{
    public static final BuilderCodec<ForgeProgress> CODEC;
    public static final KeyedCodec<ForgeProgress> KEYED_CODEC;

    private static final String LABEL_COLOR = "#FFB347";

    private String recipe = ForgeRecipes.DEFAULT_RECIPE;
    private int hits = 0;
    private String finalItemId = "";
    private int quality = 0;
    private int total = 0;

    public ForgeProgress()
    {
    }

    public ForgeProgress(@Nonnull String recipe, int hits)
    {
        this(recipe, hits, "", 0, 0);
    }

    public ForgeProgress(@Nonnull String recipe, int hits, @Nonnull String finalItemId, int quality, int total)
    {
        this.recipe = recipe.isEmpty() ? ForgeRecipes.DEFAULT_RECIPE : recipe;
        this.hits = Math.max(0, hits);
        this.finalItemId = finalItemId;
        this.quality = Math.max(0, quality);
        this.total = Math.max(0, total);
    }

    @Nonnull
    public String getRecipe() { return recipe; }

    public int getHits() { return hits; }

    /** The exact item this piece forges into, or empty to use the recipe default. */
    @Nonnull
    public String getFinalItemId() { return finalItemId; }

    /** The quality-tier rank to stamp on the finished item (host-defined; 0 = none). */
    public int getQuality() { return quality; }

    /** A fixed hits-to-finish for this piece, or 0 to let the hammer decide. */
    public int getTotal() { return total; }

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
        String line = hits <= 0
            ? "\nUnforged ingot"
            : "\nPartly forged (" + hits + " strike" + (hits == 1 ? "" : "s") + ")";
        return Message.join(description, Message.raw(line).color(LABEL_COLOR));
    }

    static
    {
        CODEC = BuilderCodec.builder(ForgeProgress.class, ForgeProgress::new)
            .append(new KeyedCodec<>("Recipe", Codec.STRING, false),
                    (e, v) -> e.recipe = (v == null || v.isEmpty()) ? ForgeRecipes.DEFAULT_RECIPE : v, e -> e.recipe).add()
            .append(new KeyedCodec<>("Hits", Codec.INTEGER, false),
                    (e, v) -> e.hits = v != null ? Math.max(0, v) : 0, e -> e.hits).add()
            .append(new KeyedCodec<>("Final", Codec.STRING, false),
                    (e, v) -> e.finalItemId = v != null ? v : "", e -> e.finalItemId).add()
            .append(new KeyedCodec<>("Quality", Codec.INTEGER, false),
                    (e, v) -> e.quality = v != null ? Math.max(0, v) : 0, e -> e.quality).add()
            .append(new KeyedCodec<>("Total", Codec.INTEGER, false),
                    (e, v) -> e.total = v != null ? Math.max(0, v) : 0, e -> e.total).add()
            .build();
        KEYED_CODEC = new KeyedCodec<>("Forge", CODEC);
    }
}
