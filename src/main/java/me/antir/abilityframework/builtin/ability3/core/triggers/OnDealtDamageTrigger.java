package me.antir.abilityframework.builtin.ability3.core.triggers;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Activates the ability when the owner deals damage. The victim seeds the target
 * buffer, so "lifesteal on hit" is ModifyStat-on-caster + anything-on-target in Execute.
 */
public class OnDealtDamageTrigger extends EventTrigger<Damage>
{
    public static final BuilderCodec<OnDealtDamageTrigger> CODEC = BuilderCodec.builder(OnDealtDamageTrigger.class, OnDealtDamageTrigger::new, Trigger.ABSTRACT_CODEC)
        .append(new KeyedCodec<>("MinDamage", ScaledFloat.CODEC), (trigger, value) -> trigger.minDamage = value, trigger -> trigger.minDamage).add()
        .build();

    private ScaledFloat minDamage = ScaledFloat.of(0.0f);

    @Override
    public TriggerFamily<Damage> family() {
        return TriggerFamily.ON_DEALT_DAMAGE;
    }

    @Override
    public void link(LinkContext ctx)
    {
        minDamage.resolve(ctx, "MinDamage");
    }

    @Override
    public boolean matches(int level, Damage damage) {
        return damage.getAmount() >= minDamage.get(level);
    }
}
