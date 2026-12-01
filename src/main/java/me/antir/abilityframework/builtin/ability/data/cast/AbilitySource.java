package me.antir.abilityframework.builtin.ability.data.cast;

import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

/**
 * A {@link Damage.EntitySource} that also records which ability fired and at what level, so engine
 * systems reading entity sources keep working and defensive systems can ask "was that a Domain?".
 *
 * <ul>
 * <li>Host projects subclass this to attach attacker snapshots as typed fields. Keep them immutable
 *     values taken at fire time: a {@code Damage} can be deferred past the caster's death.</li>
 * <li>{@link #getCaster()} is what swung (the construct, for a construct's hit); the inherited
 *     {@link #getRef()} is who is responsible (its owner). A construct has no stats, and an NPC given
 *     one as attacker NPEs inside {@code TargetStatPercentageCondition}, so retaliation and kill credit
 *     must see the owner. {@code DeployableAoeConfig} does the same.</li>
 * </ul>
 */
public class AbilitySource extends Damage.EntitySource
{
    protected final Ref<EntityStore> caster;

    protected final AbilityKey ability;
    protected final int abilityLevel;

    public AbilitySource(Ref<EntityStore> caster, Ref<EntityStore> responsible, AbilityKey ability, int abilityLevel)
    {
        super(responsible);
        this.caster = caster;
        this.ability = ability != null ? ability : AbilityKey.NONE;
        this.abilityLevel = abilityLevel;
    }

    public AbilitySource(Ref<EntityStore> caster, Ref<EntityStore> responsible, String abilityId, int abilityLevel)
    {
        this(caster, responsible, AbilityKey.of(abilityId), abilityLevel);
    }

    public Ref<EntityStore> getCaster() {
        return this.caster;
    }

    public AbilityKey getAbilityKey() {
        return this.ability;
    }

    /** {@link #getAbilityKey()} by name; empty for none. */
    public String getAbilityId() {
        return this.ability.name();
    }

    public int getAbilityLevel() {
        return this.abilityLevel;
    }
}
