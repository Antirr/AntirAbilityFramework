package me.antir.abilityframework.builtin.ability3.core.triggers;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;

/**
 * Activates the ability when its owner dies — any cause (a kill, fall, drowning, void).
 * Fires from {@code TriggerSystems.OnDeath} on the DeathComponent, ordered BEFORE the
 * native death finalizers so the Execute still sees the entity intact.
 */
public class OnDeathTrigger extends EventTrigger<Damage>
{
    public static final BuilderCodec<OnDeathTrigger> CODEC = BuilderCodec.builder(OnDeathTrigger.class, OnDeathTrigger::new, Trigger.ABSTRACT_CODEC).build();

    @Override
    public TriggerFamily<Damage> family() {
        return TriggerFamily.ON_DEATH;
    }
}
