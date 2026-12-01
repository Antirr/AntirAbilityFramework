package me.antir.abilityframework.builtin.ability3.core.action.spawn;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.NPCPlugin;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.component.construct.SummonInit;
import me.antir.abilityframework.builtin.ability3.component.construct.SummonCapacity;
import me.antir.abilityframework.builtin.ability3.component.construct.SummonSpawner;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.SummonTracker;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.component.construct.TameData;
import me.antir.abilityframework.builtin.ability3.component.construct.TamingInit;
import me.antir.abilityframework.builtin.ability3.core.registry.AbilityRegistries;
import me.antir.abilityframework.builtin.ability3.core.spawn.CapPolicies;
import me.antir.abilityframework.builtin.ability3.core.spawn.CapPolicy;
import me.antir.abilityframework.builtin.ability3.core.spawn.OwnerLostPolicies;
import me.antir.abilityframework.builtin.ability3.core.spawn.OwnerLostPolicy;
import me.antir.abilityframework.builtin.ability3.core.spawn.PlacementStrategy;
import me.antir.abilityframework.builtin.ability3.core.spawn.Placements;
import me.antir.abilityframework.builtin.ability3.core.spawn.SpawnGeometry;
import me.antir.abilityframework.builtin.ability3.core.spawn.SpawnStrategies;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.CodecResolvers.LinkedBool;
import me.antir.abilityframework.builtin.ability3.data.CodecResolvers.LinkedStrategy;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import org.joml.Vector3d;

import java.util.Arrays;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Summons an engine NPC owned by the caster. Spawns a Role-backed NPC via {@link SummonSpawner}
 * (tagged with {@link Construct} ownership,
 * tracked in the caster's {@link SummonTracker} with the usual per-group cap), and applies any
 * authored {@link SummonInit}s to it at spawn.
 *
 * <p>Every authorable field accepts a literal value OR a {@code "@Name"} reference into the
 * ability's {@code Params} (numbers/distances via {@link ScaledFloat}, strategies/booleans
 * via LinkedStrategy/LinkedBool link-time codecs, Role/Group as resolved strings). That lets a shared template
 * (Template_Summon) own one {@code SummonNpc} whose fields are all {@code @ref}s, while each child
 * summon overrides only the Params that differ.
 *
 * <p>Taming is a scalar: {@code CaptureThreshold} &lt; 0 (the default {@code -1}) = a plain ally;
 * {@code 0} = Conquer (kill to tame); {@code 0..1} = Subdue (capture at/below that health). {@code
 * Toggle} makes a re-cast recall this ability's living {@code Group} instead of spawning more.
 */
public class SummonNpcAction implements Action
{
    private static final HytaleLogger LOG = HytaleLogger.forEnclosingClass();

    public static final BuilderCodec<SummonNpcAction> CODEC;

    private String role = "";
    /** Engine pattern: a separate role spawned once this summonable is tamed; omit to reuse Role. */
    private String tamedRole = "";
    private boolean chargeScale;
    private String group = "";
    private OwnerLostPolicy onOwnerDeath = OwnerLostPolicies.DESUMMON;
    private ScaledFloat onOwnerDeathDelay = ScaledFloat.of(0.0f);
    private CapPolicy capPolicy = CapPolicies.REPLACE_OLDEST;
    private PlacementStrategy placement = Placements.CASTER;
    /** Taming threshold: &lt; 0 = plain ally (no taming); 0 = Conquer; 0..1 = Subdue capture fraction. */
    private ScaledFloat captureThreshold = ScaledFloat.of(-1.0f);
    private ScaledFloat lifetimeSeconds = ScaledFloat.of(0.0f);
    private ScaledFloat spawnDistance = ScaledFloat.of(2.0f);
    private ScaledFloat ringRadius = ScaledFloat.of(1.5f);
    private ScaledFloat leashRange = ScaledFloat.of(0.0f);
    private ScaledFloat groupCap = ScaledFloat.of(0.0f);
    private ScaledFloat count = ScaledFloat.of(1.0f);
    /** Whether the owner's per-ability {@link SummonCapacity}
     *  bonus lifts this summonable's cap (the "this type can hold more" unlock). */
    private boolean expandable;
    /** Re-cast while this group is alive unsummons it instead of spawning (needs a Group). */
    private boolean toggle;
    /** Also tame on the owner's killing blow (always implied at CaptureThreshold 0). */
    private boolean tameOnDeath;
    /** Authored per-summon setup applied at spawn (extra component attachers beyond taming). */
    private SummonInit[] inits = new SummonInit[0];

    @Override
    public void link(LinkContext ctx)
    {
        // "@Name" string-param references resolve to literals here (Role/Group/TamedRole).
        role = ctx.resolveString(role);
        tamedRole = ctx.resolveString(tamedRole);
        group = ctx.resolveString(group);
        count.resolve(ctx, "Count");
        count.validateRange(ctx, "Count", 0.0f, AbilityContext.MAX_TARGETS);
        lifetimeSeconds.resolve(ctx, "LifetimeSeconds");
        lifetimeSeconds.validateRange(ctx, "LifetimeSeconds", 0.0f, Float.MAX_VALUE);
        groupCap.resolve(ctx, "GroupCap");
        spawnDistance.resolve(ctx, "SpawnDistance");
        ringRadius.resolve(ctx, "RingRadius");
        leashRange.resolve(ctx, "LeashRange");
        onOwnerDeathDelay.resolve(ctx, "OnOwnerDeathDelay");
        captureThreshold.resolve(ctx, "CaptureThreshold");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        int groupCapValue = Math.max(0, Math.round(ctx.scaled(groupCap)));
        float captureThresholdValue = ctx.scaled(captureThreshold);
        boolean toggleValue = toggle;

        // Pick the role: attitude is provider-driven (one role suffices), but an optional TamedRole
        // lets a summonable diverge once tamed (drops/AI/kit). A plain summon (CaptureThreshold < 0)
        // is always tamed; a taming summon is tamed only once the owner has captured it (TameData).
        boolean tamingSummon = captureThresholdValue >= 0.0f;
        for (SummonInit init : inits) if (init instanceof TamingInit) { tamingSummon = true; break; }
        boolean isTamed = true;
        if (tamingSummon)
        {
            AbilityData casterData = ctx.commandBuffer.getComponent(ctx.caster, AbilityData.getComponentType());
            isTamed = TameData.isTamed(casterData, ctx.program.id);
        }
        String roleId = isTamed && tamedRole != null && !tamedRole.isEmpty() ? tamedRole : role;
        if (roleId == null || roleId.isEmpty() || !NPCPlugin.get().hasRoleName(roleId))
        {
            LOG.at(Level.WARNING).log("SummonNpc: unknown NPC role '%s'", roleId);
            return;
        }
        int roleIndex = NPCPlugin.get().getIndex(roleId);

        // Toggle: a re-cast while this ability's group still has living summons recalls them
        // instead of spawning more (domain-style on/off, scoped to this summonable's group).
        if (toggleValue && desummonExisting(ctx)) return;

        TransformComponent transform = ctx.commandBuffer.getComponent(ctx.caster, TransformComponent.getComponentType());
        if (transform == null) return;
        HeadRotation head = ctx.commandBuffer.getComponent(ctx.caster, HeadRotation.getComponentType());
        float yaw = head != null ? head.getRotation().yaw() : transform.getRotation().yaw();

        SpawnGeometry geometry = new SpawnGeometry(0.0f, 0, ctx.scaled(spawnDistance));
        Vector3d base = placement.position(ctx, geometry);
        if (base == null)
        {
            // FirstTarget with a target present but unusable aborts; no target falls back to the caster.
            if (ctx.targetCount > 0) return;
            base = Placements.CASTER.position(ctx, geometry);
            if (base == null) return;
        }
        Rotation3f rotation = new Rotation3f(0.0f, yaw, 0.0f);

        int spawnCount = Math.max(1, Math.round(ctx.scaled(count) * (chargeScale ? ctx.chargeFraction : 1.0f)));

        // Cap management mirrors SpawnConstructAction: prune dead, then fail-trim or remove oldest.
        // Expandable summonables add the owner's per-ability SummonCapacity bonus to the base cap.
        SummonTracker tracker = ctx.ensureComponent(ctx.caster, SummonTracker.getComponentType());
        int effectiveCap = groupCapValue;
        if (expandable && groupCapValue > 0)
        {
            SummonCapacity capacity = ctx.commandBuffer.getComponent(ctx.caster, SummonCapacity.getComponentType());
            if (capacity != null) effectiveCap = groupCapValue + capacity.bonus(ctx.program.id);
        }
        if (effectiveCap > 0)
        {
            int alive = tracker.pruneAndCount(ctx.store, group);
            int overflow = alive + spawnCount - effectiveCap;
            if (overflow > 0)
            {
                spawnCount = capPolicy.resolveOverflow(ctx, tracker, group, spawnCount, overflow);
                if (spawnCount <= 0) return;
            }
        }

        float lifetime = ctx.scaled(lifetimeSeconds);

        UUIDComponent ownerUuidComp = ctx.commandBuffer.getComponent(ctx.caster, UUIDComponent.getComponentType());
        final UUID ownerUuid = ownerUuidComp != null ? ownerUuidComp.getUuid() : null;
        final Ref<EntityStore> owner = ctx.caster;
        final String abilityId = ctx.program.id;
        final String spawnGroup = group;
        final int casterLevel = ctx.level;
        final long castId = ctx.castId;
        final float leash = ctx.scaled(leashRange);
        final String ownerLost = SpawnStrategies.OWNER_LOST_POLICIES.nameOf(onOwnerDeath);
        final float ownerLostDelay = ctx.scaled(onOwnerDeathDelay);
        final float npcLifetime = lifetime;
        final Rotation3f spawnRotation = rotation;
        final Vector3d basePoint = base;
        final float ring = ctx.scaled(ringRadius);
        final int rolesIdx = roleIndex;
        final int finalCount = spawnCount;
        // A taming summon (CaptureThreshold >= 0) carries a TamingInit alongside any explicit Init entries.
        SummonInit[] effectiveInits = inits;
        if (tamingSummon && captureThresholdValue >= 0.0f)
        {
            effectiveInits = Arrays.copyOf(inits, inits.length + 1);
            effectiveInits[inits.length] = new TamingInit(captureThresholdValue, tameOnDeath);
        }
        final SummonInit[] spawnInits = effectiveInits;

        ctx.commandBuffer.run(store ->
        {
            for (int i = 0; i < finalCount; i++)
            {
                Vector3d position = new Vector3d(basePoint);
                if (finalCount > 1)
                {
                    double angle = Math.PI * 2.0 * i / finalCount;
                    position.add(Math.cos(angle) * ring, 0.0, Math.sin(angle) * ring);
                }
                SummonSpawner.spawn(store, owner, ownerUuid, rolesIdx, position, spawnRotation,
                    abilityId, spawnGroup, casterLevel, castId, leash, ownerLost, ownerLostDelay, spawnInits, npcLifetime);
            }
        });

        // Toggle summons carry their cooldown on the DESUMMON, not the summon: the activator
        // already spent the charge, so refund it here (a recall re-cast hits desummonExisting and
        // returns before this, keeping its cooldown). Non-toggle summons keep the normal cooldown.
        if (toggleValue && ctx.slot >= 0)
        {
            long cooldownTicks = Math.round(ctx.program.cooldownSeconds.get(ctx.level) * ctx.tps());
            if (cooldownTicks > 0)
                AbilityBooks.adjustChargeTimer(ctx.commandBuffer, ctx.caster, ctx.program.id, -cooldownTicks, ctx.tps());
        }
    }

    /** Recalls the caster's living summons of this {@code group} (shared with UnsummonNpc). */
    private boolean desummonExisting(AbilityContext ctx)
    {
        return UnsummonNpcAction.recall(ctx, group);
    }

    static
    {
        CODEC = BuilderCodec.builder(SummonNpcAction.class, SummonNpcAction::new)
            .append(new KeyedCodec<>("Role", Codec.STRING), (a, v) -> a.role = v, a -> a.role)
            .documentation("Wild/untamed engine NPC Role id (literal or \"@Name\" Param).").add()
            .append(new KeyedCodec<>("TamedRole", Codec.STRING), (a, v) -> a.tamedRole = v, a -> a.tamedRole)
            .documentation("Role spawned once tamed (e.g. Tamed_Boar); omit to reuse Role.").add()
            .append(new KeyedCodec<>("Count", ScaledFloat.CODEC), (a, v) -> a.count = v, a -> a.count).add()
            .append(new KeyedCodec<>("ChargeScale", Codec.BOOLEAN), (a, v) -> a.chargeScale = v != null && v, a -> a.chargeScale)
            .documentation("Scale Count by the cast's charge fraction.").add()
            .append(new KeyedCodec<>("LifetimeSeconds", ScaledFloat.CODEC), (a, v) -> a.lifetimeSeconds = v, a -> a.lifetimeSeconds)
            .documentation("0 = no auto-despawn (lives until owner-loss/desummon).").add()
            .append(new KeyedCodec<>("Group", Codec.STRING), (a, v) -> a.group = v, a -> a.group).add()
            .append(new KeyedCodec<>("GroupCap", ScaledFloat.CODEC), (a, v) -> a.groupCap = v, a -> a.groupCap)
            .documentation("Base max living members of Group per owner; 0 = unlimited.").add()
            .append(new KeyedCodec<>("Expandable", LinkedBool.CODEC), (a, v) -> a.expandable = v, a -> a.expandable)
            .documentation("Let the owner's per-ability SummonCapacity bonus raise GroupCap (ExpandSummonCapacity).").add()
            .append(new KeyedCodec<>("CapPolicy", LinkedStrategy.codec(SpawnStrategies.CAP_POLICIES, "ReplaceOldest")), (a, v) -> a.capPolicy = v, a -> a.capPolicy).add()
            .append(new KeyedCodec<>("Placement", LinkedStrategy.codec(SpawnStrategies.PLACEMENTS, "Caster")), (a, v) -> a.placement = v, a -> a.placement).add()
            .append(new KeyedCodec<>("SpawnDistance", ScaledFloat.CODEC), (a, v) -> a.spawnDistance = v, a -> a.spawnDistance)
            .documentation("Blocks in front of the caster to place the summon (non-target placements).").add()
            .append(new KeyedCodec<>("RingRadius", ScaledFloat.CODEC), (a, v) -> a.ringRadius = v, a -> a.ringRadius)
            .documentation("Spawn circle radius when Count > 1.").add()
            .append(new KeyedCodec<>("LeashRange", ScaledFloat.CODEC), (a, v) -> a.leashRange = v, a -> a.leashRange)
            .documentation("Teleport back to the owner past this distance; 0 = off.").add()
            .append(new KeyedCodec<>("OnOwnerDeath", LinkedStrategy.codec(SpawnStrategies.OWNER_LOST_POLICIES, OwnerLostPolicies.DESUMMON.policyName())), (a, v) -> a.onOwnerDeath = v, a -> a.onOwnerDeath)
            .documentation("Registered owner-lost policy name (Continue, Desummon, ...); also applies on owner logout/removal. "
                    + "Continue keeps the summon on its own lifetime and ignores the owner's death entirely.").add()
            .append(new KeyedCodec<>("OnOwnerDeathDelay", ScaledFloat.CODEC), (a, v) -> a.onOwnerDeathDelay = v, a -> a.onOwnerDeathDelay)
            .documentation("Desummon only: seconds the summon outlives its lost owner before it goes. 0 = leaves with them.").add()
            .append(new KeyedCodec<>("Toggle", LinkedBool.CODEC), (a, v) -> a.toggle = v, a -> a.toggle)
            .documentation("Re-cast while this Group has a living summon recalls it instead of spawning (summon/unsummon toggle).").add()
            .append(new KeyedCodec<>("CaptureThreshold", ScaledFloat.CODEC), (a, v) -> a.captureThreshold = v, a -> a.captureThreshold)
            .documentation("Taming: < 0 = plain ally (default); 0 = Conquer (kill to tame); 0..1 = Subdue capture-health fraction.").add()
            .append(new KeyedCodec<>("TameOnDeath", LinkedBool.CODEC), (a, v) -> a.tameOnDeath = v, a -> a.tameOnDeath)
            .documentation("Subdue summons: also tame on the owner's killing blow (implied at CaptureThreshold 0).").add()
            .append(new KeyedCodec<>("Init", new ArrayCodec<>(AbilityRegistries.SUMMON_INITS, SummonInit[]::new)), (a, v) -> a.inits = v, a -> a.inits)
            .documentation("Extra per-summon setup applied at spawn (component attachers beyond taming).").add()
            .build();
    }
}
