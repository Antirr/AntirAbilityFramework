package me.antir.abilityframework.builtin.ability3.component.construct;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.data.Factions;

/**
 * Per-entity faction + flock affiliation, carried by players AND NPCs alike — the shared label two
 * things consult to decide whether to be hostile. Read by {@link
 * me.antir.abilityframework.systems.construct.SummonAttitudeSystem}: same faction (or same flock) →
 * friendly, otherwise an explicit cross-faction relation from {@link Factions} applies, otherwise no
 * opinion (fall through to the role's default).
 *
 * <p>Because attitude only governs NPC targeting, faction friendliness stops NPCs from aggroing
 * faction-mates without ever restraining what a player may attack — the exact asymmetry wanted
 * ("NPCs don't attack each other/players, players can attack anyone"). A summon with no faction of
 * its own inherits its owner's, so a player's whole menagerie shares their side automatically.
 *
 * <p>{@code factionId}/{@code flockId} are matched case-insensitively; a flock is a tighter group
 * within a faction (flock-mates are always friendly, even before faction relations resolve).
 */
public class FactionMembership implements Component<EntityStore>
{
    public static final BuilderCodec<FactionMembership> CODEC = BuilderCodec.builder(FactionMembership.class, FactionMembership::new)
        .append(new KeyedCodec<>("Faction", Codec.STRING), (c, v) -> c.factionId = v, c -> c.factionId)
        .add()
        .append(new KeyedCodec<>("Flock", Codec.STRING), (c, v) -> c.flockId = v, c -> c.flockId)
        .add()
        .afterDecode(FactionMembership::normalize)
        .build();

    public String factionId = "";
    public String flockId = "";

    public static ComponentType<EntityStore, FactionMembership> getComponentType() {
        return AbilitiesModule.factionMembershipType();
    }

    private void normalize()
    {
        if (factionId == null) factionId = "";
        if (flockId == null) flockId = "";
    }

    public boolean hasFaction() {
        return factionId != null && !factionId.isEmpty();
    }

    public boolean hasFlock() {
        return flockId != null && !flockId.isEmpty();
    }

    /** Whether this and {@code other} share a non-empty flock (the tightest allied bond). */
    public boolean sameFlock(FactionMembership other) {
        return other != null && hasFlock() && flockId.equalsIgnoreCase(other.flockId);
    }

    /** Whether this and {@code other} share a non-empty faction. */
    public boolean sameFaction(FactionMembership other) {
        return other != null && hasFaction() && factionId.equalsIgnoreCase(other.factionId);
    }

    @Override
    public Component<EntityStore> clone()
    {
        FactionMembership copy = new FactionMembership();
        copy.factionId = factionId;
        copy.flockId = flockId;
        return copy;
    }
}
