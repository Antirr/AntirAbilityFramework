package me.antir.abilityframework.builtin.ability3.combat.block;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nullable;

/**
 * Pluggable "is this entity actively blocking?" seam, queried by victim-side damage systems
 * (e.g. the ARCANE hit-zone resolver forcing blocked hits onto a forearm). Content plugins
 * register implementations via {@link BlockingProviders#register}: the framework ships an
 * {@link AbilityDataFlagBlockingProvider} default (guard abilities SetFlag "Blocking" while
 * channeling); SwordTaleOnline can add its guard-channel scan, etc.
 */
public interface BlockingProvider
{
    /**
     * Non-null when the entity is actively blocking. Called on the damage path — must be cheap
     * and allocation-light.
     */
    @Nullable
    BlockState query(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> victim);

    /**
     * A live block. {@code coneHalfAngleDeg} is the provider's frontal-cone half-angle in
     * degrees; {@code <= 0} means "use the consumer's default" (e.g. the limb profile's
     * configured block cone).
     */
    record BlockState(float coneHalfAngleDeg)
    {
        /** A block with no cone opinion — the consumer applies its own default. */
        public static final BlockState DEFAULT = new BlockState(-1f);
    }
}
