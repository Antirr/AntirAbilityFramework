package me.antir.abilityframework.builtin.ability.api.combat;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.markers.combat.Parry;
import me.antir.abilityframework.builtin.ability.components.markers.combat.Perilous;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Registry of {@link ParryModifier}s. Copy-on-write: registered at setup, read per damage event. */
public final class ParryModifiers
{
    private static final List<ParryModifier> MODIFIERS = new CopyOnWriteArrayList<>();

    private ParryModifiers() {}

    public static void register(@Nonnull ParryModifier modifier)
    {
        MODIFIERS.add(modifier);
    }

    public static boolean isEmpty() {
        return MODIFIERS.isEmpty();
    }

    /** Any single false is final; later modifiers are not asked. */
    public static boolean parryable(@Nonnull Store<EntityStore> store, @Nonnull ComponentAccessor<EntityStore> access,
                                    @Nonnull Ref<EntityStore> defender, @Nullable Ref<EntityStore> attacker,
                                    @Nonnull Damage damage, @Nonnull Parry parry)
    {
        for (ParryModifier modifier : MODIFIERS)
        {
            if (!modifier.parryable(store, access, defender, attacker, damage, parry)) return false;
        }
        return true;
    }

    public static void parried(@Nonnull Store<EntityStore> store, @Nonnull ComponentAccessor<EntityStore> access,
                               @Nonnull Ref<EntityStore> defender, @Nullable Ref<EntityStore> attacker,
                               @Nonnull Damage damage, @Nonnull Parry parry, float prevented, float timing)
    {
        for (ParryModifier modifier : MODIFIERS)
            modifier.onParry(store, access, defender, attacker, damage, parry, prevented, timing);
    }

    public static void pierced(@Nonnull Store<EntityStore> store, @Nonnull ComponentAccessor<EntityStore> access,
                               @Nonnull Ref<EntityStore> defender, @Nullable Ref<EntityStore> attacker,
                               @Nonnull Damage damage, @Nonnull Perilous perilous, float landed, float removed)
    {
        for (ParryModifier modifier : MODIFIERS)
            modifier.onPierced(store, access, defender, attacker, damage, perilous, landed, removed);
    }
}
