package me.antir.abilityframework.builtin.ability.components.constructEntities;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.AbilityModule;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * What being somebody's summon means to an engine NPC: who called it, what called it, how it can be
 * won, and what happens when the caller goes away. Not a {@code ConstructEntity}: the framework must
 * not drive a summon's Role, brain or pathing.
 *
 * <ul>
 * <li>Ownership is a UUID; a Ref is only ever a cache ({@link #owner}).</li>
 * <li>Taming modes are numbers, not an enum. Conquer: {@code captureThreshold 0}, the owner's
 *     killing blow wins it. Subdue: {@code captureThreshold > 0}, beaten to that health fraction and
 *     taken alive (plus {@link #tameOnDeath} for the lenient variant). Plain ally: spawns
 *     {@code tamed}, which every taming system skips.</li>
 * <li>Attitude is not stored: {@code SummonSystems.AttitudeLens} derives it from {@link #tamed}.
 *     The engine's attitude override expires and would turn a pet on its owner.</li>
 * </ul>
 */
public final class Summoned implements Component<EntityStore>
{
    // ======================== OWNER-LOST POLICY ========================
    /** The summon carries on alone; only its own lifetime ends it. */
    public static final byte ON_OWNER_LOST_CONTINUE = 0;
    /** The summon leaves with its owner, after {@link #ownerLostDelaySeconds}. */
    public static final byte ON_OWNER_LOST_DESPAWN = 1;
    /** The summon stays but goes wild. */
    public static final byte ON_OWNER_LOST_RELEASE = 2;

    /** @return the policy for an authored name, or -1 when nothing matches. */
    public static byte parsePolicy(@Nullable String name)
    {
        if (name == null || name.isEmpty()) return -1;
        if (name.equalsIgnoreCase("Continue")) return ON_OWNER_LOST_CONTINUE;
        if (name.equalsIgnoreCase("Despawn") || name.equalsIgnoreCase("Desummon")) return ON_OWNER_LOST_DESPAWN;
        if (name.equalsIgnoreCase("Release") || name.equalsIgnoreCase("Wild")) return ON_OWNER_LOST_RELEASE;
        return -1;
    }

    public static final BuilderCodec<Summoned> CODEC = BuilderCodec.builder(Summoned.class, Summoned::new)
        .append(new KeyedCodec<>("Owner", Codec.STRING), (s, v) -> s.ownerUuid = parseUuid(v), s -> s.ownerUuid == null ? null : s.ownerUuid.toString())
        .documentation("The summoner's UUID.").add()
        .append(new KeyedCodec<>("Ability", Codec.STRING), (s, v) -> s.abilityId = v == null ? "" : v, s -> s.abilityId)
        .documentation("The summon ability that put it here; the key its taming record is filed under.").add()
        .append(new KeyedCodec<>("Group", Codec.STRING), (s, v) -> s.group = v == null ? "" : v, s -> s.group)
        .documentation("The recall group; what Recall and a Toggle re-cast address.").add()
        .<Integer>append(new KeyedCodec<>("Level", Codec.INTEGER), (s, v) -> s.casterLevel = v, s -> s.casterLevel)
        .documentation("The caster's ability level at the moment it was summoned.").add()
        .<Long>append(new KeyedCodec<>("Called", Codec.LONG), (s, v) -> s.summonedAtTick = v, s -> s.summonedAtTick)
        .documentation("World tick it was called on; what a cap reads to pick the oldest.").add()
        .<Float>append(new KeyedCodec<>("Leash", Codec.FLOAT), (s, v) -> s.leashRange = v, s -> s.leashRange)
        .documentation("Blocks from the owner past which it is pulled back; 0 = off.").add()
        .<Integer>append(new KeyedCodec<>("OnOwnerLost", Codec.INTEGER), (s, v) -> s.ownerLostPolicy = v.byteValue(), s -> (int) s.ownerLostPolicy)
        .documentation("0 Continue, 1 Despawn, 2 Release.").add()
        .<Float>append(new KeyedCodec<>("OwnerLostDelay", Codec.FLOAT), (s, v) -> s.ownerLostDelaySeconds = v, s -> s.ownerLostDelaySeconds)
        .documentation("Seconds a Despawn summon outlives a lost owner.").add()
        .append(new KeyedCodec<>("Tamed", Codec.BOOLEAN), (s, v) -> s.tamed = v != null && v, s -> s.tamed)
        .documentation("Whether it answers to its owner yet; a non-taming summon spawns true.").add()
        .<Float>append(new KeyedCodec<>("CaptureThreshold", Codec.FLOAT), (s, v) -> s.captureThreshold = v, s -> s.captureThreshold)
        .documentation("Health fraction at/below which it can be taken alive; 0 = kill to tame.").add()
        .append(new KeyedCodec<>("TameOnDeath", Codec.BOOLEAN), (s, v) -> s.tameOnDeath = v != null && v, s -> s.tameOnDeath)
        .documentation("Whether the owner's killing blow also wins it (implied at threshold 0).").add()
        .append(new KeyedCodec<>("Assist", Codec.BOOLEAN), (s, v) -> s.assist = v != null && v, s -> s.assist)
        .documentation("Auto-aggro whatever its owner fights or is hit by.").add()
        .append(new KeyedCodec<>("LoseOnDeath", Codec.BOOLEAN), (s, v) -> s.loseTameOnDeath = v != null && v, s -> s.loseTameOnDeath)
        .documentation("Whether dying costs its owner the relationship; it has to be won again.").add()
        .<Integer>append(new KeyedCodec<>("UpkeepStat", Codec.INTEGER), (s, v) -> s.upkeepStat = v, s -> s.upkeepStat)
        .documentation("Stat index the upkeep is drawn from; -1 for a summon that costs nothing to hold.").add()
        .<Float>append(new KeyedCodec<>("Upkeep", Codec.FLOAT), (s, v) -> s.upkeepPerSecond = v, s -> s.upkeepPerSecond)
        .documentation("Per-second drain on the owner while this body stands; 0 = free.").add()
        .build();

    // ======================== PROVENANCE ========================
    @Nullable
    public UUID ownerUuid;
    public String abilityId = "";
    public String group = "";
    public int casterLevel;

    /** What a full cap reads to decide which one goes. */
    public long summonedAtTick;

    public float leashRange;
    public byte ownerLostPolicy = ON_OWNER_LOST_DESPAWN;
    public float ownerLostDelaySeconds;

    // ======================== TAMING ========================
    /** True once this summon is the owner's; a plain (non-taming) summon spawns true. */
    public boolean tamed = true;
    /** Subdue: health fraction in [0,1] at/below which it can be taken alive. 0 = kill to tame. */
    public float captureThreshold;
    /** Whether the owner's killing blow wins it. Implied true at {@link #captureThreshold} 0. */
    public boolean tameOnDeath;
    /** Assist mode: it joins whatever fight its owner is in. */
    public boolean assist;

    /**
     * Whether death ends the relationship (must be won again). Banked at summon time because a death
     * hook has no cast to read it from. Only a death does this; recall and upkeep exhaustion remove.
     */
    public boolean loseTameOnDeath;

    // ======================== UPKEEP ========================
    /** {@code EntityStatType} index drained while standing, or -1 for free (0 is a real stat). */
    public int upkeepStat = -1;

    /** Per-body cost per second, resolved at the call; a cap is thus a budget as well as a headcount. */
    public float upkeepPerSecond;

    /** Tick the owner was first found gone; 0 while present. Session-only grace period. */
    public transient long ownerLostAtTick;

    public static ComponentType<EntityStore, Summoned> getComponentType() {
        return AbilityModule.get().getSummonedComponentType();
    }

    public boolean isOwnedBy(@Nullable UUID uuid) {
        return uuid != null && this.ownerUuid != null && this.ownerUuid.equals(uuid);
    }

    /** An empty or absent group matches every group. */
    public boolean isInGroup(@Nullable String group) {
        return group == null || group.isEmpty() || this.group.equalsIgnoreCase(group);
    }

    /** The owner as a live Ref, or null when they are offline, dead or in another world. */
    @Nullable
    public Ref<EntityStore> owner(ComponentAccessor<EntityStore> access)
    {
        if (this.ownerUuid == null) return null;
        Ref<EntityStore> ref = access.getExternalData().getRefFromUUID(this.ownerUuid);
        return ref != null && ref.isValid() ? ref : null;
    }

    /** Always true for a Conquer summon. */
    public boolean tamesOnDeath() {
        return this.tameOnDeath || this.captureThreshold <= 0.0f;
    }

    public boolean capturesAlive() {
        return this.captureThreshold > 0.0f;
    }

    @Nullable
    private static UUID parseUuid(@Nullable String text)
    {
        if (text == null || text.isEmpty()) return null;
        try { return UUID.fromString(text); }
        catch (IllegalArgumentException e) { return null; }
    }

    @Override
    public Component<EntityStore> clone()
    {
        Summoned copy = new Summoned();
        copy.ownerUuid = this.ownerUuid;
        copy.abilityId = this.abilityId;
        copy.group = this.group;
        copy.casterLevel = this.casterLevel;
        copy.summonedAtTick = this.summonedAtTick;
        copy.leashRange = this.leashRange;
        copy.ownerLostPolicy = this.ownerLostPolicy;
        copy.ownerLostDelaySeconds = this.ownerLostDelaySeconds;
        copy.tamed = this.tamed;
        copy.captureThreshold = this.captureThreshold;
        copy.tameOnDeath = this.tameOnDeath;
        copy.assist = this.assist;
        copy.loseTameOnDeath = this.loseTameOnDeath;
        copy.upkeepStat = this.upkeepStat;
        copy.upkeepPerSecond = this.upkeepPerSecond;
        return copy;
    }
}
