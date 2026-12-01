package me.antir.abilityframework.builtin.ability7.runtime;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;

/**
 * Damage an ability7 hook dealt: an ordinary entity source (the caster, so kill credit, death
 * messages and every native system read it as before) that also says which ability it came from. The
 * engine keeps the source on the death info, so a kill can be credited to the ability that landed it.
 */
public final class A7DamageSource extends Damage.EntitySource
{
    private final int abilityIndex;

    public A7DamageSource(@Nonnull Ref<EntityStore> caster, int abilityIndex)
    {
        super(caster);
        this.abilityIndex = abilityIndex;
    }

    /** The ability's asset index, or -1 when the hook had none (a bare frame). */
    public int abilityIndex() {
        return abilityIndex;
    }
}
