package me.antir.abilityframework.builtin.ability7.builtin.projectilecatch;

import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.Ability7Module;
import me.antir.abilityframework.builtin.ability7.core.status.StatusType;
import me.antir.abilityframework.builtin.ability7.core.status.Statuses;

/**
 * Sub-plugin: projectiles flying at a {@code ProjectileCatch} wearer are caught instead of landing, on
 * a shell out from the hitbox (nearer the faster they fly). The projectile is snapshotted where it
 * stopped (position, rotation, velocity, model) and removed, its damage and hit effects never happen,
 * and a frozen copy with the same model hangs there. The copy is pushed and turned out of the way of a
 * wearer walking at it, the nearer the more, and flies on as a live projectile once it falls out of
 * the field.
 *
 * <ul>
 * <li>Status {@code ProjectileCatch} (typed, session-only), raised by the op {@code CatchProjectiles}.</li>
 * <li>{@link CatchSystems.Shell} catches on the shell; {@link CatchSystems.Arm} / {@link CatchSystems.ArmLegacy}
 *     hook each projectile's impact handler as the backstop at the hitbox; {@link CatchSystems.Filter}
 *     cancels whatever projectile damage still reaches a wearer.</li>
 * <li>{@link CatchSystems.Hold} parts and releases the stand-ins ({@link FrozenProjectile}); {@link Relaunch}
 *     rebuilds the live projectile.</li>
 * </ul>
 *
 * Manifest dependency is optional, so with Ability7 switched off this registers nothing.
 */
public final class Ability7ProjectileCatchModule extends JavaPlugin
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    static StatusType<ProjectileCatch> CATCH;
    private static ComponentType<EntityStore, FrozenProjectile> frozen;

    public Ability7ProjectileCatchModule(JavaPluginInit init) {
        super(init);
    }

    @Override
    protected void setup()
    {
        if (Ability7Module.get() == null)
        {
            LOGGER.atInfo().log("[ability7] projectile catch idle: Ability7 is not running");
            return;
        }
        ComponentRegistryProxy<EntityStore> registry = getEntityStoreRegistry();
        CATCH = Statuses.register(registry, "ProjectileCatch", ProjectileCatch.class, ProjectileCatch::new, Statuses.Lifetime.SESSION);
        frozen = registry.registerComponent(FrozenProjectile.class, FrozenProjectile::new);
        registry.registerSystem(new CatchSystems.Arm());
        registry.registerSystem(new CatchSystems.ArmLegacy());
        registry.registerSystem(new CatchSystems.Shell());
        registry.registerSystem(new CatchSystems.Filter());
        registry.registerSystem(new CatchSystems.Hold());
        // Registered before assets load, so ability files can use it.
        Ability7.extensions().op("CatchProjectiles", CatchOps.CatchSpec.CODEC, "Seconds");
    }

    public static StatusType<ProjectileCatch> catchType() {
        return CATCH;
    }

    public static ComponentType<EntityStore, FrozenProjectile> frozenType() {
        return frozen;
    }
}
