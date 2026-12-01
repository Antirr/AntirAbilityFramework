package me.antir.abilityframework.builtin.ability.data.actions.summon;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.NPCPlugin;
import com.hypixel.hytale.server.core.modules.entitystats.asset.EntityStatType;
import me.antir.abilityframework.util.EntityStatsUtil;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityRefs;
import me.antir.abilityframework.builtin.ability.data.summon.SummonTames;
import me.antir.abilityframework.builtin.ability.data.summon.TameRecord;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.actions.resource.ICost;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.constructEntity.Placement;
import me.antir.abilityframework.builtin.ability.data.cooldown.CooldownKeys;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.summon.SummonSpawner;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.builtin.ability.components.constructEntities.Summoned;
import me.antir.abilityframework.components.PendingAttach;
import org.bson.BsonArray;
import org.bson.BsonDocument;
import org.bson.BsonValue;
import org.joml.Vector3d;

import javax.annotation.Nullable;
import java.util.logging.Level;

/**
 * Calls owned NPCs into the world. The engine's NPC brain drives the body (pathing, targeting,
 * combat); the framework keeps only the relationship ({@link Summoned}, {@link TameRecord}).
 *
 * <pre>
 * { "SummonNpc": { "Role": "Divine_Dog_Wild", "TamedRole": "Divine_Dog",
 *                  "Group": "DivineDogs", "Count": 2, "Cap": 2, "Spread": 1.5,
 *                  "At": { "Offset": { "Forward": 2, "Flat": true } },
 *                  "Leash": 24, "OnOwnerLost": "Despawn",
 *                  "Toggle": true,
 *                  "Upkeep": { "Stat": "CursedEnergy", "Amount": 2 },
 *                  "Taming": { "Capture": 0.25, "OnDeath": true, "LoseOnDeath": true } } }
 * </pre>
 *
 * <ul>
 * <li>{@code "Role"} (comma-separated allowed, for template Names) or {@code "Roles"}: one creature
 *     or a set called together. Resolved at fire time (NPC packs may load later); any unknown role
 *     refuses the whole press.</li>
 * <li>{@code "Group"}: defaults to the ability id. {@code "Count"} counts sets; {@code "Cap"} counts
 *     bodies. {@code "OnCap"}: {@code ReplaceOldest} (default), {@code Refuse}, {@code Trim}.</li>
 * <li>{@code "Toggle"}: a press while the group has anything alive recalls instead.</li>
 * <li>{@code "Taming"}: the summon arrives hostile until won. {@code Capture} is the health fraction
 *     for a live capture (0 = must be killed); {@code OnDeath} lets a kill win it;
 *     {@code LoseOnDeath} makes a death (never a recall) cost the relationship. The ability stays
 *     castable, since summoning is the only way to fight it. {@code "TamedRole"}: a different role
 *     once tamed (not allowed with a set).</li>
 * <li>{@code "Upkeep"} {@code { Stat, Amount }}: per body per second, drawn from the owner; a body
 *     the owner cannot pay for is removed (not killed, so {@code LoseOnDeath} cannot fire).</li>
 * <li>{@code "Recast"}: seconds on the ability's own cooldown row, armed by
 *     {@code SummonTamingSystems.Sweep} when the last body leaves the world however it left. A
 *     {@link RecastGate} refuses the press meanwhile; recalling is never gated.</li>
 * <li>Upkeep and recast are resolved at the call and banked (on the body and the record): the
 *     ending has no cast to resolve a formula in.</li>
 * </ul>
 */
public final class SummonNpc implements IAction
{
    private static final HytaleLogger LOG = HytaleLogger.forEnclosingClass();

    /** More than this from one cast is an authoring mistake. */
    private static final int MAX_COUNT = 32;

    private static final byte ON_CAP_REPLACE_OLDEST = 0;
    private static final byte ON_CAP_REFUSE = 1;
    private static final byte ON_CAP_TRIM = 2;

    private final String[] roles;
    private final String tamedRole;
    private final String group;
    private final int groupKey;
    private final Value count;
    private final Value cap;
    private final byte onCap;
    private final Placement at;
    private final Value spread;
    private final Value lifetime;
    private final Value leash;
    private final byte ownerLostPolicy;
    private final Value ownerLostDelay;
    private final boolean toggle;
    private final boolean taming;
    private final Value captureThreshold;
    private final boolean tameOnDeath;
    private final boolean loseTameOnDeath;
    /** 0 when this summon has no recast. */
    private final Value recast;
    /** -1 when holding one is free. */
    private final int upkeepStat;
    /** Per body, per second. */
    private final Value upkeep;

    public SummonNpc(String[] roles, String tamedRole, String group, int groupKey, Value count, Value cap, byte onCap,
                     Placement at, Value spread, Value lifetime, Value leash, byte ownerLostPolicy,
                     Value ownerLostDelay, boolean toggle, boolean taming, Value captureThreshold, boolean tameOnDeath,
                     boolean loseTameOnDeath, Value recast, int upkeepStat, Value upkeep)
    {
        this.loseTameOnDeath = loseTameOnDeath;
        this.upkeepStat = upkeepStat;
        this.upkeep = upkeep;
        this.recast = recast;
        this.roles = roles;
        this.tamedRole = tamedRole;
        this.group = group;
        this.groupKey = groupKey;
        this.count = count;
        this.cap = cap;
        this.onCap = onCap;
        this.at = at;
        this.spread = spread;
        this.lifetime = lifetime;
        this.leash = leash;
        this.ownerLostPolicy = ownerLostPolicy;
        this.ownerLostDelay = ownerLostDelay;
        this.toggle = toggle;
        this.taming = taming;
        this.captureThreshold = captureThreshold;
        this.tameOnDeath = tameOnDeath;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);

        // A set stays one summoning: two rows would be two toggles, caps and recalls on one press.
        String[] roles = readRoles(config, out);
        if (roles.length == 0) return;

        String tamedRole = Bson.str(config, "TamedRole", "");
        if (!tamedRole.isEmpty() && roles.length > 1)
        {
            out.error("TamedRole", "cannot be written beside Roles — a set has no single tamed form");
            return;
        }

        String group = Bson.str(config, "Group", null);
        if (group == null || group.isEmpty()) group = out.abilityId();

        byte onCap = ON_CAP_REPLACE_OLDEST;
        String capName = Bson.str(config, "OnCap", null);
        if (capName != null && !capName.isEmpty())
        {
            if (capName.equalsIgnoreCase("ReplaceOldest")) onCap = ON_CAP_REPLACE_OLDEST;
            else if (capName.equalsIgnoreCase("Refuse")) onCap = ON_CAP_REFUSE;
            else if (capName.equalsIgnoreCase("Trim")) onCap = ON_CAP_TRIM;
            else out.error("OnCap", "'" + capName + "' is not a cap policy — write ReplaceOldest, Refuse or Trim");
        }

        byte ownerLost = Summoned.ON_OWNER_LOST_DESPAWN;
        String lostName = Bson.str(config, "OnOwnerLost", null);
        if (lostName != null && !lostName.isEmpty())
        {
            byte parsed = Summoned.parsePolicy(lostName);
            if (parsed < 0) out.error("OnOwnerLost", "'" + lostName + "' is not a policy — write Continue, Despawn or Release");
            else ownerLost = parsed;
        }

        // Taming is declared by the block's presence.
        BsonValue tamingBody = Bson.get(config, "Taming");
        boolean taming = tamingBody != null && !tamingBody.isNull();
        BsonDocument tamingConfig = taming ? Bson.asDoc(tamingBody) : null;

        // Only when written, or priced tooltips would show a cooldown the ability does not have.
        if (Bson.has(config, "Recast"))
            out.require(new RecastGate(CooldownKeys.ability(out.abilityId()), out.abilityId()));

        // Resolved to an index once (the upkeep beat runs per body per tick); unknown is an error.
        BsonValue upkeepBody = Bson.get(config, "Upkeep");
        int upkeepStat = -1;
        Value upkeep = out.value(null, "Upkeep.Amount", 0.0f);
        if (upkeepBody != null && !upkeepBody.isNull())
        {
            BsonDocument upkeepConfig = Bson.asDoc(upkeepBody);
            String statName = Bson.str(upkeepConfig, "Stat", "");
            if (statName == null || statName.isEmpty())
            {
                out.error("Upkeep.Stat", "an upkeep names the stat it drinks from");
                return;
            }
            upkeepStat = EntityStatType.getAssetMap() == null ? Integer.MIN_VALUE : EntityStatsUtil.getStatIndex(statName);
            if (upkeepStat == Integer.MIN_VALUE)
            {
                out.error("Upkeep.Stat", "'" + statName + "' is not an entity stat");
                return;
            }
            // Tagged as a cost so cost modifiers reach it.
            upkeep = out.value(Bson.get(upkeepConfig, "Amount"), "Upkeep.Amount", 0.0f, ICost.TAG_COST, statName);
        }

        out.emit(new SummonNpc(
            roles,
            tamedRole,
            group,
            AbilityRefs.KEYS.intern(group),
            out.value(Bson.get(config, "Count"), "Count", 1.0f),
            out.value(Bson.get(config, "Cap"), "Cap", 0.0f),
            onCap,
            Placement.compile(Bson.get(config, "At"), out),
            out.value(Bson.get(config, "Spread"), "Spread", 1.5f),
            out.value(Bson.get(config, "Lifetime"), "Lifetime", 0.0f),
            out.value(Bson.get(config, "Leash"), "Leash", 0.0f),
            ownerLost,
            out.value(Bson.get(config, "OwnerLostDelay"), "OwnerLostDelay", 0.0f),
            Bson.bool(config, "Toggle", false),
            taming,
            out.value(tamingConfig == null ? null : Bson.get(tamingConfig, "Capture"), "Taming.Capture", 0.0f),
            tamingConfig != null && Bson.bool(tamingConfig, "OnDeath", false),
            tamingConfig != null && Bson.bool(tamingConfig, "LoseOnDeath", false),
            out.value(Bson.get(config, "Recast"), "Recast", 0.0f),
            upkeepStat,
            upkeep));
    }

    // ======================== RUNNING ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;
        if (!(ctx.getStore() instanceof CommandBuffer<EntityStore> commandBuffer)) return;

        Ref<EntityStore> caster = ctx.getCasterRef();
        String abilityId = ctx.program().id();
        long tick = ctx.tick();

        TameRecord record = SummonTames.find(commandBuffer, caster, abilityId);

        if (record != null && record.lost) return;

        // Read from the saved book, not the in-session refs, so it survives a relog.
        if (this.toggle && Recall.recall(ctx, commandBuffer, this.group, this.groupKey))
        {
            ctx.worked = true;
            return;
        }

        boolean tamed = !this.taming || (record != null && record.tamed);

        // Not at compile: NPC assets may load after abilities.
        int[] roleIndexes = resolveRoles(tamed, abilityId);
        if (roleIndexes == null) return;

        Vector3d base = this.at.resolve(ctx);
        if (base == null) return;

        TransformComponent transform = commandBuffer.getComponent(caster, TransformComponent.getComponentType());
        if (transform == null) return;
        HeadRotation head = commandBuffer.getComponent(caster, HeadRotation.getComponentType());
        float yaw = head != null ? head.getRotation().yaw() : transform.getRotation().yaw();

        // Count is sets; the cap counts bodies.
        int wanted = clampCount(Math.round(this.count.get(ctx)) * roleIndexes.length);
        if (wanted <= 0) return;

        int spawnCount = makeRoom(ctx, commandBuffer, wanted);
        if (spawnCount <= 0) return;

        UUIDComponent ownerUuid = commandBuffer.getComponent(caster, UUIDComponent.getComponentType());
        SummonSpawner.Request request = new SummonSpawner.Request(
            caster,
            ownerUuid != null ? ownerUuid.getUuid() : null,
            abilityId,
            this.group,
            ctx.getLevel(),
            tick,
            Math.max(0.0f, this.leash.get(ctx)),
            this.ownerLostPolicy,
            Math.max(0.0f, this.ownerLostDelay.get(ctx)),
            Math.max(0.0f, this.lifetime.get(ctx)),
            tamed,
            this.taming ? Math.max(0.0f, this.captureThreshold.get(ctx)) : 0.0f,
            !this.taming || this.tameOnDeath,
            record != null && record.assist,
            this.loseTameOnDeath,
            this.upkeepStat,
            Math.max(0.0f, this.upkeep.get(ctx)));

        float ring = Math.max(0.0f, this.spread.get(ctx));
        Rotation3f rotation = new Rotation3f(0.0f, yaw, 0.0f);
        final int finalCount = spawnCount;

        // NPCPlugin.spawnEntity needs a live Store, so it runs from the buffer's hook.
        commandBuffer.run(store ->
        {
            for (int i = 0; i < finalCount; i++)
            {
                Vector3d position = new Vector3d(base);
                if (finalCount > 1 && ring > 0.0f)
                {
                    double angle = Math.PI * 2.0 * i / finalCount;
                    position.add(Math.cos(angle) * ring, 0.0, Math.sin(angle) * ring);
                }

                // Round-robin, so a trimmed set still puts out one of each.
                Ref<EntityStore> summon = SummonSpawner.spawn(store, request,
                    roleIndexes[i % roleIndexes.length], position, rotation);
                if (summon == null) continue;

                // Also filed in the session refs so Held.X and Tell can address it.
                AbilityRefs refs = PendingAttach.attach(store, caster, AbilityRefs.getComponentType(),
                    AbilityRefs::new, tick);
                refs.spawned(this.groupKey, summon, tick);
            }
        });

        // Per press, not per body.
        TameRecord row = SummonTames.ensureRow(commandBuffer, caster, abilityId, tick);
        row.timesSummoned++;

        // Banked every call and spent by the Sweep.
        row.recastSeconds = Math.max(0.0f, this.recast.get(ctx));
        ctx.worked = true;
    }

    private static int clampCount(int wanted) {
        return Math.max(0, Math.min(MAX_COUNT, wanted));
    }

    /** Null (with a warning) when any role is unknown: all or nothing. */
    @Nullable
    private int[] resolveRoles(boolean tamed, String abilityId)
    {
        // TamedRole is only allowed on a single role, so this is one for one.
        String[] wanted = tamed && !this.tamedRole.isEmpty() ? new String[] { this.tamedRole } : this.roles;

        int[] indexes = new int[wanted.length];
        for (int i = 0; i < wanted.length; i++)
        {
            if (!NPCPlugin.get().hasRoleName(wanted[i]))
            {
                LOG.at(Level.WARNING).log("SummonNpc: ability '%s' names unknown NPC role '%s'", abilityId, wanted[i]);
                return null;
            }
            indexes[i] = NPCPlugin.get().getIndex(wanted[i]);
        }
        return indexes;
    }

    /** Empty on a load error. */
    private static String[] readRoles(@Nullable BsonDocument config, AbilityCompile out)
    {
        BsonValue many = Bson.get(config, "Roles");
        if (many != null && many.isArray())
        {
            BsonArray array = many.asArray();
            String[] roles = new String[array.size()];
            int kept = 0;
            for (BsonValue entry : array)
            {
                String role = Bson.asString(entry);
                if (role != null && !role.isEmpty()) roles[kept++] = role;
            }
            if (kept == array.size() && kept > 0) return roles;
            out.error("Roles", "holds an entry that is not an NPC Role id");
            return new String[0];
        }

        // Comma-separated, because a template parameterises Role through a Name, which is one string.
        String one = Bson.str(config, "Role", null);
        if (one == null || one.isEmpty())
        {
            out.error("Role", "names nothing to summon — write the NPC Role id, or Roles for a set");
            return new String[0];
        }
        if (one.indexOf(',') < 0) return new String[] { one };

        String[] split = one.split(",");
        String[] roles = new String[split.length];
        for (int i = 0; i < split.length; i++)
        {
            roles[i] = split[i].trim();
            if (roles[i].isEmpty())
            {
                out.error("Role", "'" + one + "' has an empty entry — a trailing or doubled comma");
                return new String[0];
            }
        }
        return roles;
    }

    /** Applies the cap (over pruned, living members) and returns how many may spawn. */
    private int makeRoom(AbilityContext ctx, CommandBuffer<EntityStore> commandBuffer, int wanted)
    {
        int capValue = Math.max(0, Math.round(this.cap.get(ctx)));
        if (capValue <= 0) return wanted;

        Ref<EntityStore> caster = ctx.getCasterRef();
        capValue += SummonTames.capacityBonus(commandBuffer, caster, ctx.program().id());

        int alive = SummonTames.pruneAndCount(commandBuffer, caster, this.group);
        int overflow = alive + wanted - capValue;
        if (overflow <= 0) return wanted;

        switch (this.onCap)
        {
            case ON_CAP_REFUSE:
                return 0;
            case ON_CAP_TRIM:
                return Math.max(0, wanted - overflow);
            default:
                for (int i = 0; i < overflow; i++)
                {
                    Ref<EntityStore> oldest = SummonTames.oldestInGroup(commandBuffer, caster, this.group);
                    if (oldest == null) break;

                    // Dropped from the book now, or the next pass would pick the same body again.
                    Recall.remove(commandBuffer, caster, oldest);
                }
                return wanted;
        }
    }
}
