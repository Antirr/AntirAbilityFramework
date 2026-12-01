package me.antir.abilityframework.builtin.forge.data;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.forge.components.ForgeStationRegistry;
import me.antir.abilityframework.builtin.forge.interactions.ForgeCollectInteraction;

import javax.annotation.Nullable;

/**
 * Optional seam a host plugin installs (via {@link ForgeContent#setCollectResolver}) to take over what a
 * <em>completed</em> forge station yields on collect. This is how SwordTaleOnline layers success/fail/break
 * odds + quality onto the shared forge without the core knowing about them. If no resolver is installed, or
 * the resolver returns {@link Yield#unhandled()}, {@link ForgeCollectInteraction} falls back to the stock
 * deterministic mint ({@link ForgeRecipes#finishedItem}). Only consulted for complete stations — an
 * unfinished piece is always returned as-is.
 */
public interface ForgeCollectResolver
{
    /**
     * @return what the player receives, or {@link Yield#unhandled()} to defer to the default mint. A handled
     *         yield with a {@code null} stack means "the piece was consumed and produced nothing" (a break).
     */
    Yield resolveComplete(Store<EntityStore> store, Ref<EntityStore> player, ForgeStationRegistry.Slot slot);

    /** The outcome of a resolved collect. */
    final class Yield
    {
        private static final Yield UNHANDLED = new Yield(false, null, null);

        private final boolean handled;
        @Nullable private final ItemStack stack;
        @Nullable private final String message;

        private Yield(boolean handled, @Nullable ItemStack stack, @Nullable String message)
        {
            this.handled = handled;
            this.stack = stack;
            this.message = message;
        }

        /** Defer to the forge's default mint. */
        public static Yield unhandled() { return UNHANDLED; }

        /** A handled result: hand the player {@code stack} (may be null = nothing) with an optional message. */
        public static Yield of(@Nullable ItemStack stack, @Nullable String message)
        {
            return new Yield(true, stack, message);
        }

        public boolean handled() { return handled; }

        @Nullable public ItemStack stack() { return stack; }

        @Nullable public String message() { return message; }
    }
}
