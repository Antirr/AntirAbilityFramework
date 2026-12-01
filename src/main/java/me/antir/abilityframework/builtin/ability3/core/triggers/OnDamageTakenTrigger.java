package me.antir.abilityframework.builtin.ability3.core.triggers;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Activates the ability when the owner takes damage. The attacker (when known) seeds
 * the target buffer, so thorns-style retaliation is a plain DealDamage in Execute.
 */
public class OnDamageTakenTrigger extends EventTrigger<Damage>
{
    public static final BuilderCodec<OnDamageTakenTrigger> CODEC = BuilderCodec.builder(OnDamageTakenTrigger.class, OnDamageTakenTrigger::new, Trigger.ABSTRACT_CODEC)
        .append(new KeyedCodec<>("MinDamage", ScaledFloat.CODEC), (t, v) -> t.minDamage = v, t -> t.minDamage).add()
        .build();

    private ScaledFloat minDamage = ScaledFloat.of(0.0f);

    @Override
    public TriggerFamily<Damage> family() {
        return TriggerFamily.ON_DAMAGE_TAKEN;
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
