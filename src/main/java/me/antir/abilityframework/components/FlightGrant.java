package me.antir.abilityframework.components;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.AbilityFrameworkPlugin;

/**
 * A granted-flight LEASE: while this rides a player, {@code MovementSystems.Flight} keeps their
 * {@code FlyMode} raised and takes it away again when {@link #expiresTick} passes.
 *
 * <p>Beside {@link MovementOverrides} in the base and not in gen-4, for that table's own reason:
 * flight is a property of the movement struct, and the struct has one owner. The override table
 * covers its float and boolean fields; this covers the one field the table deliberately cannot model,
 * {@code MovementSettings.fly}, which is a {@code FlyMode} enum with no numeric mode to compose.
 * Between them, nothing else in any module ever writes that struct.
 *
 * <h2>Why granting flight needs a component at all</h2>
 * {@code MovementSettings} is rebuilt from config defaults by THREE engine paths that announce
 * nothing: {@code PlayerMovementManagerSystems.PostAssignmentSystem} on every entity add,
 * {@code GameModeTypeState} apply/unapply on the death and spectator gamemodes, and
 * {@code ModelSystems.PlayerUpdateMovementManager} on any model swap at all — which a wardrobe change
 * is. A grant written once and never checked therefore stops being true the first time its holder
 * changes clothes or respawns, and nothing anywhere notices.
 *
 * <p>The lease is what lets something notice. {@code MovementSystems.Flight} compares the LIVE
 * setting against it once a tick and re-grants when they disagree — see that system for why the
 * re-assert lives in a tick rather than in three change systems.
 *
 * <h2>Session-only, on purpose</h2>
 * Registered with a bare supplier and no codec, so nothing about it reaches disk. The deadline is an
 * absolute world tick, and that counter does not survive a restart: a persisted lease would come back
 * holding a deadline either already past or unreachably far away, and the failure mode of the second
 * is a player who cannot come down. A login rebuilds movement settings from defaults regardless.
 */
public final class FlightGrant implements Component<EntityStore>
{
    /** The absolute world tick the grant lapses on. */
    public long expiresTick;

    /** Blocks per second of horizontal flight, republished whenever the lease re-asserts. */
    public float horizontalSpeed = 3.0f;

    /** Blocks per second of vertical flight. */
    public float verticalSpeed = 2.0f;

    public static ComponentType<EntityStore, FlightGrant> getComponentType() {
        return AbilityFrameworkPlugin.flightGrantType();
    }

    @Override
    public Component<EntityStore> clone()
    {
        FlightGrant copy = new FlightGrant();
        copy.expiresTick = this.expiresTick;
        copy.horizontalSpeed = this.horizontalSpeed;
        copy.verticalSpeed = this.verticalSpeed;
        return copy;
    }
}
