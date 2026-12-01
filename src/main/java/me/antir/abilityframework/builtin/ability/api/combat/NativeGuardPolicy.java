package me.antir.abilityframework.builtin.ability.api.combat;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.markers.combat.Guard;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Supplies the {@link Guard} numbers for an engine-native block, which has no ability file to author
 * them. Asked per defender. Per-hit quality stays with {@link GuardModifier}, as for authored guards.
 *
 * @see NativeGuard for installing one
 */
public interface NativeGuardPolicy
{
    /**
     * The stance this defender's native block raises, or null to raise none (exempts the entity).
     * Called when the block goes up, not per hit.
     *
     * @param store  for attribute and stat reads
     * @param access the tick's command buffer, for components
     */
    @Nullable
    Stance stance(@Nonnull Store<EntityStore> store, @Nonnull ComponentAccessor<EntityStore> access,
                  @Nonnull Ref<EntityStore> defender);

    /**
     * One native block's guard and parry window. {@code parrySeconds} 0 means no parry.
     * {@code parryCooldownSeconds} is the only rate limit on re-opening the window by mashing block.
     */
    record Stance(@Nonnull Guard.Mode mode, float amount, float angle, float staminaPerHit,
                  @Nonnull String stat, float parrySeconds, float parryAngle, float parryCooldownSeconds,
                  @Nonnull String parryExposes, float parryExposeSeconds,
                  @Nonnull String parryRiposte, float parryRiposteSeconds, float parryGrace)
    {
        public Stance
        {
            mode = mode != null ? mode : Guard.Mode.Multiply;
            stat = stat != null && !stat.isEmpty() ? stat : "Stamina";
            staminaPerHit = Math.max(0.0f, staminaPerHit);
            parrySeconds = Math.max(0.0f, parrySeconds);
            parryCooldownSeconds = Math.max(0.0f, parryCooldownSeconds);
            parryExposes = parryExposes != null ? parryExposes : "";
            parryRiposte = parryRiposte != null ? parryRiposte : "";
            parryGrace = Math.max(0.0f, parryGrace);
        }

        /** Without expose/riposte marker names, for a host with no marker files. */
        public Stance(@Nonnull Guard.Mode mode, float amount, float angle, float staminaPerHit,
                      @Nonnull String stat, float parrySeconds, float parryAngle, float parryCooldownSeconds)
        {
            this(mode, amount, angle, staminaPerHit, stat, parrySeconds, parryAngle, parryCooldownSeconds,
                "", 2.0f, "", 0.45f, 0.0f);
        }

        /** Mitigation only: no parry window, no upkeep. */
        public static Stance blocking(float amount, float angle)
        {
            return new Stance(Guard.Mode.Multiply, amount, angle, 0.0f, "Stamina", 0.0f, 0.0f, 0.0f);
        }
    }
}
