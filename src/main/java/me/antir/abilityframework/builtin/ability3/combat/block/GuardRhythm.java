package me.antir.abilityframework.builtin.ability3.combat.block;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.component.resource.PendingComponents;

import javax.annotation.Nonnull;

/**
 * <b>Mashing the guard makes it worse, not unavailable.</b> Tracks how many times in a row a defender
 * has re-raised their guard without earning the rest that clears the count, and turns that into a
 * multiplier on the next parry window.
 *
 * <p>This is what a guard has INSTEAD of a re-raise cooldown, and the difference is the point. A
 * cooldown answers a mash by doing nothing, which reads as the game dropping inputs and teaches a
 * player nothing about why. This answers it with a guard that goes up exactly when asked and is
 * simply worse at reading: first re-raise inside the window keeps most of it, the second is down to
 * roughly a third, and further ones sit on a floor small enough that only an accidental parry lands.
 * A panicking defender can still block — they just cannot parry their way out of the corner they
 * mashed themselves into.
 *
 * <p><b>The counter clears by RESTING, not by waiting out a timer.</b> Any raise that arrives more
 * than {@code recoverSeconds} after the previous one resets it to zero, so the way back to a full
 * window is to stop spamming — the same currency the mechanic is denominated in.
 *
 * <p>Kept in {@link AbilityData} rather than on {@link GuardState} because the whole mechanic is
 * about consecutive RAISES, and {@code GuardState} is removed between them — a counter stored there
 * would reset every time the guard came down, which is precisely the case being detected.
 */
public final class GuardRhythm
{
    /** Consecutive re-raises so far. */
    private static final int KEY_SPAM = DataKeys.intern("GuardSpamCount");
    /** World tick of the last raise, for the rest test. */
    private static final int KEY_LAST_RAISE = DataKeys.intern("GuardLastRaise");

    private GuardRhythm() {}

    /**
     * Registers a raise and returns the multiplier its parry window has earned.
     *
     * @param recoverSeconds quiet time between raises that clears the counter
     * @param decay          fraction of the window kept per consecutive re-raise (0.6 = each is 60%
     *                       of the last)
     * @param floor          smallest multiplier the decay can reach
     * @return {@code 1.0} for a fresh guard, decreasing toward {@code floor} while mashed
     */
    public static float onRaise(@Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer,
                                @Nonnull Ref<EntityStore> defender, long tick, int tps,
                                float recoverSeconds, float decay, float floor)
    {
        if (decay >= 1f || decay <= 0f) return 1f;

        AbilityData data = PendingComponents.ensure(store, commandBuffer, defender, AbilityData.getComponentType());

        long last = (long) data.getNumber(KEY_LAST_RAISE, 0);
        long restTicks = Math.max(1L, Math.round((double) recoverSeconds * tps));

        // A tick stamp from a previous session is meaningless against a restarted counter, and would
        // read as "raised very recently" forever. Treat anything in the future as no history at all.
        boolean rested = last <= 0L || tick < last || tick - last >= restTicks;
        int step = rested ? 0 : (int) data.getNumber(KEY_SPAM, 0) + 1;

        data.setNumber(KEY_SPAM, step);
        data.setNumber(KEY_LAST_RAISE, tick);

        if (step <= 0) return 1f;

        float scale = 1f;
        for (int i = 0; i < step && scale > floor; i++) scale *= decay;
        return Math.max(floor, scale);
    }

    /** The spam step recorded for this defender, without registering a raise (HUD/debug reads). */
    public static int step(@Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Ref<EntityStore> defender)
    {
        AbilityData data = commandBuffer.getComponent(defender, AbilityData.getComponentType());
        return data == null ? 0 : (int) data.getNumber(KEY_SPAM, 0);
    }
}
