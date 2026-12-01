package me.antir.abilityframework.builtin.ability.api.combat;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.markers.combat.Guard;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Registry of {@link GuardModifier}s. All run in registration order and compose. Copy-on-write:
 * registered at setup, read per damage event. Empty means the authored guard applies unchanged.
 */
public final class GuardModifiers
{
    private static final List<GuardModifier> MODIFIERS = new CopyOnWriteArrayList<>();

    private GuardModifiers() {}

    public static void register(@Nonnull GuardModifier modifier)
    {
        MODIFIERS.add(modifier);
    }

    public static boolean isEmpty() {
        return MODIFIERS.isEmpty();
    }

    /** Threads the guarded amount through every modifier and clamps to {@code [0, incoming]}. */
    public static float apply(@Nonnull Store<EntityStore> store, @Nonnull ComponentAccessor<EntityStore> access,
                              @Nonnull Ref<EntityStore> defender, @Nullable Ref<EntityStore> attacker,
                              @Nonnull Damage damage, @Nonnull Guard guard, float incoming, float guarded)
    {
        float value = guarded;
        for (GuardModifier modifier : MODIFIERS)
            value = modifier.modify(store, access, defender, attacker, damage, guard, incoming, value);
        return Math.clamp(value, 0.0f, incoming);
    }

    public static void blocked(@Nonnull Store<EntityStore> store, @Nonnull ComponentAccessor<EntityStore> access,
                               @Nonnull Ref<EntityStore> defender, @Nullable Ref<EntityStore> attacker,
                               @Nonnull Damage damage, @Nonnull Guard guard, float removed)
    {
        for (GuardModifier modifier : MODIFIERS)
            modifier.onBlock(store, access, defender, attacker, damage, guard, removed);
    }

    public static void broke(@Nonnull Store<EntityStore> store, @Nonnull ComponentAccessor<EntityStore> access,
                             @Nonnull Ref<EntityStore> defender, @Nullable Ref<EntityStore> attacker,
                             @Nonnull Damage damage, @Nonnull Guard guard)
    {
        for (GuardModifier modifier : MODIFIERS)
            modifier.onBreak(store, access, defender, attacker, damage, guard);
    }
}
