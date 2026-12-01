package me.antir.abilityframework.builtin.ability3.core.triggers;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;

/**
 * Activates the ability when the owner's damage kills its victim (predicted fatal:
 * the victim's remaining health does not survive the event's amount). The dying victim
 * seeds the target buffer.
 */
public class OnKillTrigger extends EventTrigger<Damage>
{
    public static final BuilderCodec<OnKillTrigger> CODEC = BuilderCodec.builder(OnKillTrigger.class, OnKillTrigger::new, Trigger.ABSTRACT_CODEC).build();

    @Override
    public TriggerFamily<Damage> family() {
        return TriggerFamily.ON_KILL;
    }
}
