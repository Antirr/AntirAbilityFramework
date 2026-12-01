package me.antir.abilityframework.builtin.ability3.component.construct;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.core.spawn.OwnerLostPolicies;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * THE construct identity component (design doc 8): every entity an ability spawns —
 * projectile, summon, barrier anchor, marker — carries one. Holds provenance (who made
 * me, with what, at what level), the owning-asset link ({@link #assetId} into
 * ConstructDefinitions, which ConstructAssetSystem uses to attach asset-declared
 * behaviors at spawn), and the leash/owner-lost policies. The owner link persists as a
 * UUID; the Ref is a lazily-relinked cache via the engine's entitiesByUuid map.
 *
 * <p>{@link Behaviors} stays a separate component on purpose: behavior ticking is
 * archetype-scoped, so a construct without behaviors (the common projectile at scale)
 * never enters the behavior system at all.
 */
public class Construct implements Component<EntityStore>
{
    public static final BuilderCodec<Construct> CODEC;

    public UUID ownerUuid;
    public String abilityId = "";
    /** Construct asset id ({@code constructs/*.json}) this entity was spawned from; empty = ad-hoc. */
    public String assetId = "";
    public String group = "";
    public int casterLevelAtSpawn = 1;
    /**
     * The cast's charge fraction at spawn (like {@link #casterLevelAtSpawn}, provenance a
     * construct-side list can scale by): re-enters construct-run contexts as
     * {@code ctx.chargeFraction}, so Charge conditions and {@code charge} expressions work
     * for the construct's whole life. 1 when the spawning cast had no charging; rewritable
     * later via the SetCharge action.
     */
    public float chargeAtSpawn = 1.0f;
    /** The cast's stepped charge LEVEL at spawn (completed Thresholds steps); re-enters as {@code ctx.chargeLevel}. */
    public int chargeLevelAtSpawn;
    public int rngSeed;
    /** Teleport-back distance, checked slowly and staggered; 0 = no leash (design doc 8.9). */
    public float leashRange;
    /** OnOwnerDeath/logout policy NAME, resolved through SpawnStrategies.OWNER_LOST_POLICIES (design doc 8.9). */
    public String ownerLostPolicy = OwnerLostPolicies.CONTINUE.policyName();
    /**
     * Grace period the {@code Desummon} policy waits before the construct actually goes: 0 leaves
     * with the owner on the spot, {@code >0} lets it outlive them by that many seconds (a domain
     * that lingers a beat after its caster falls). Read by {@link ConstructDespawn}; ignored by
     * {@code Continue}, which keeps the construct on its OWN lifetime regardless.
     */
    public float ownerLostDelaySeconds;
    /** Set once a delayed owner-lost despawn is armed, so a second owner-lost signal can't stack another. */
    public transient boolean despawnArmed;
    /**
     * The construct entity that SPAWNED this one (a barrier's wave shikigami, nested
     * spawns); null when an actor cast it directly. The parent tracks its children in
     * {@link ConstructChildren}; when it is removed, {@link #parentLostPolicy} decides
     * whether this child follows it out.
     */
    public UUID parentUuid;
    /** On-parent-removed policy NAME (same registry as {@link #ownerLostPolicy}); default: follow the parent out. */
    public String parentLostPolicy = OwnerLostPolicies.DESUMMON.policyName();
    /** Session-local; never persisted. */
    public long castId;

    /**
     * The constructs THIS construct spawned (a barrier's wave shikigami, nested spawns) —
     * the parent-side half of {@link #parentUuid}, maintained by SpawnConstruct and read
     * by ConstructCascadeSystem when this entity is removed. Lazy: null until the first
     * child, so plain projectiles never pay for it. Session-scoped; stale entries are
     * skipped at cascade time.
     */
    private transient List<UUID> children;

    private transient Ref<EntityStore> ownerRefCache;

    public static ComponentType<EntityStore, Construct> getComponentType() {
        return AbilitiesModule.getConstructType();
    }

    /** The owner entity, relinked lazily through entitiesByUuid; null if absent/unloaded. */
    public Ref<EntityStore> owner(Store<EntityStore> store)
    {
        if (ownerRefCache != null && ownerRefCache.isValid()) return ownerRefCache;
        if (ownerUuid == null) return null;
        ownerRefCache = store.getExternalData().getRefFromUUID(ownerUuid);
        return ownerRefCache;
    }

    public boolean isOwnedBy(UUID uuid) {
        return ownerUuid != null && ownerUuid.equals(uuid);
    }

    public void addChild(UUID child)
    {
        if (children == null) children = new ArrayList<>(4);
        children.add(child);
    }

    /** Children spawned by this construct; null when it never spawned any. */
    public List<UUID> children() {
        return children;
    }

    @Override
    public Component<EntityStore> clone()
    {
        Construct copy = new Construct();
        copy.ownerUuid = ownerUuid;
        copy.abilityId = abilityId;
        copy.assetId = assetId;
        copy.group = group;
        copy.casterLevelAtSpawn = casterLevelAtSpawn;
        copy.chargeAtSpawn = chargeAtSpawn;
        copy.chargeLevelAtSpawn = chargeLevelAtSpawn;
        copy.rngSeed = rngSeed;
        copy.leashRange = leashRange;
        copy.ownerLostPolicy = ownerLostPolicy;
        copy.ownerLostDelaySeconds = ownerLostDelaySeconds;
        copy.parentUuid = parentUuid;
        copy.parentLostPolicy = parentLostPolicy;
        copy.castId = castId;
        return copy;
    }

    static
    {
        CODEC = BuilderCodec.builder(Construct.class, Construct::new)
                .append(new KeyedCodec<>("Owner", Codec.UUID_BINARY), (c, v) -> c.ownerUuid = v, c -> c.ownerUuid).add()
                .append(new KeyedCodec<>("Ability", Codec.STRING), (c, v) -> c.abilityId = v, c -> c.abilityId).add()
                .append(new KeyedCodec<>("Asset", Codec.STRING), (c, v) -> c.assetId = v, c -> c.assetId).add()
                .append(new KeyedCodec<>("Group", Codec.STRING), (c, v) -> c.group = v, c -> c.group).add()
                .append(new KeyedCodec<>("Level", Codec.INTEGER), (c, v) -> c.casterLevelAtSpawn = v, c -> c.casterLevelAtSpawn).add()
                .append(new KeyedCodec<>("Charge", Codec.FLOAT), (c, v) -> c.chargeAtSpawn = v, c -> c.chargeAtSpawn).add()
                .append(new KeyedCodec<>("ChargeLevel", Codec.INTEGER), (c, v) -> c.chargeLevelAtSpawn = v, c -> c.chargeLevelAtSpawn).add()
                .append(new KeyedCodec<>("Seed", Codec.INTEGER), (c, v) -> c.rngSeed = v, c -> c.rngSeed).add()
                .append(new KeyedCodec<>("Leash", Codec.FLOAT), (c, v) -> c.leashRange = v, c -> c.leashRange).add()
                .append(new KeyedCodec<>("OnOwnerLost", Codec.STRING), (c, v) -> c.ownerLostPolicy = v, c -> c.ownerLostPolicy).add()
                .append(new KeyedCodec<>("OnOwnerLostDelay", Codec.FLOAT), (c, v) -> c.ownerLostDelaySeconds = v, c -> c.ownerLostDelaySeconds).add()
                .append(new KeyedCodec<>("ParentConstruct", Codec.UUID_BINARY), (c, v) -> c.parentUuid = v, c -> c.parentUuid).add()
                .append(new KeyedCodec<>("OnParentLost", Codec.STRING), (c, v) -> c.parentLostPolicy = v, c -> c.parentLostPolicy).add()
                .build();
    }
}
