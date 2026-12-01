package me.antir.abilityframework.builtin.ability3.component.Marker;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.AbilityFrameworkPlugin;

import java.util.UUID;

/**
 * "The marker's next hit(s) on you land amplified" (design doc
 * docs/domain-barrier-design.md §3) — formerly {@code SureHitMark}, renamed to kill the
 * confusion with {@code SureHitMarker} (the domain wave-share designation): applied by an
 * instant domain's one-shot sure-hit or the {@code MarkSureHit} action, consumed by
 * {@code SureHitSystems.MarkerSystem} when the marking entity damages the carrier — the
 * hit gets the stored bonus folded in through DamageModifiers. Session-local.
 */
public class DamageAmpMark implements Component<EntityStore>
{
    public UUID markerUuid;
    public int charges = 1;
    public long expiryTick;
    public float multiplier = 1.5f;
    public float flatBonus;

    public static ComponentType<EntityStore, DamageAmpMark> getComponentType() {
        return AbilityFrameworkPlugin.damageAmpMarkType();
    }

    @Override
    public Component<EntityStore> clone()
    {
        DamageAmpMark copy = new DamageAmpMark();
        copy.markerUuid = markerUuid;
        copy.charges = charges;
        copy.expiryTick = expiryTick;
        copy.multiplier = multiplier;
        copy.flatBonus = flatBonus;
        return copy;
    }
}
