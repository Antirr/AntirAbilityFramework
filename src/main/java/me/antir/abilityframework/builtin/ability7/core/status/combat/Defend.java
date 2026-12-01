package me.antir.abilityframework.builtin.ability7.core.status.combat;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.SystemGroup;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.math.vector.Vector3dUtil;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageEventSystem;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageModule;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatValue;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.runtime.Casts;
import me.antir.abilityframework.builtin.ability7.runtime.EndReason;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * What {@link Parry}, {@link Guard} and {@link Perilous} do to a hit. One system, so the precedence
 * (deflected, guarded, pierced, or taken) is one chain of ifs that cannot come apart.
 *
 * <ul>
 * <li>Queried on {@code Defending} (Guard or Parry): a hit on anyone else never reaches it. Ability7
 *     writes statuses straight to the store in its flush, so a guard raised this tick is already in the
 *     archetype (gen-4 had to visit every entity because its marks were still queued).</li>
 * <li>{@link Perilous} on the attacker decides whether either defence is asked; a parry beats a guard;
 *     a window that does not claim the hit (lapsed, off-arc, refused) falls through to the guard.</li>
 * <li>In the engine's filter group: a parry cancels before the hit applies, and later systems see the
 *     guard's reduction. The only place a guard reduces a hit; hosts adjust through
 *     {@link DefenceListener}.</li>
 * </ul>
 */
public final class Defend extends DamageEventSystem
{
    private static final double MIN_FACING_SQ = 1.0e-6;

    @Nullable
    @Override
    public Query<EntityStore> getQuery() {
        return CombatStatuses.DEFENDING.query();
    }

    @Override
    public SystemGroup<EntityStore> getGroup() {
        return DamageModule.get().getFilterDamageGroup();
    }

    @Override
    public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                       @Nonnull CommandBuffer<EntityStore> commands, @Nonnull Damage damage)
    {
        if (damage.isCancelled()) return;
        Ref<EntityStore> defender = chunk.getReferenceTo(index);
        long now = store.getExternalData().getWorld().getTick();

        // Lapsed reads as absent here, not when the sweep gets to it.
        Parry parry = CombatStatuses.PARRY.get(commands, defender, now);
        Guard guard = CombatStatuses.GUARD.get(commands, defender, now);
        if (parry == null && guard == null) return;

        Ref<EntityStore> attacker = attackerOf(damage);
        float angle = angleBetween(commands, defender, attacker);
        Perilous perilous = CombatStatuses.PERILOUS.get(commands, attacker, now);
        DefenceListener.Hit hit = new DefenceListener.Hit(store, commands, defender, attacker, damage, angle, now);

        // A window that a perilous blow refused stays open (it was never tested), and the guard may still help.
        boolean beaten = false;
        if (parry != null && angle <= parry.angle())
        {
            if (perilous != null && !perilous.parryable()) beaten = true;
            else if (parryable(hit, parry))
            {
                parried(hit, parry);
                return;
            }
        }

        if (guard != null && angle <= guard.angle())
        {
            // The guard owns every Pierced from here, including the window's, so one hit raises it once.
            guarded(hit, guard, perilous);
            return;
        }

        if (beaten) pierced(hit, perilous, parry.reactions(), damage.getAmount(), 0f);
    }

    // ======================== PARRY ========================
    private static boolean parryable(DefenceListener.Hit hit, Parry parry)
    {
        for (DefenceListener l : CombatStatuses.listeners())
        {
            if (!l.parryable(hit, parry)) return false;
        }
        return true;
    }

    /** The hit is called off, the window closes (or chains on its grace), and the attacker is left open. */
    private static void parried(DefenceListener.Hit hit, Parry parry)
    {
        // Read before chaining: it rewrites the deadline.
        float timing = parry.timing(hit.now());
        float prevented = hit.damage().getAmount();
        hit.damage().setCancelled(true);
        if (!parry.chain(hit.now())) hit.commands().tryRemoveComponent(hit.defender(), CombatStatuses.PARRY.componentType());
        if (parry.interruptSelf()) Casts.endAll(hit.store(), hit.commands(), hit.defender(), EndReason.Interrupted);

        // Host arithmetic first, so the authored hook reads the moved meter.
        for (DefenceListener l : CombatStatuses.listeners()) l.parried(hit, parry, prevented, timing);
        Reactions r = parry.reactions();
        Reactions.run(r.onParry(), hit.store(), hit.commands(), hit.defender(), hit.attacker(), r.abilityIndex(),
            prevented, prevented, timing, hit.angle());

        if (parry.interruptAttacker() && hit.attacker() != null)
            Casts.endAll(hit.store(), hit.commands(), hit.attacker(), EndReason.Interrupted);
    }

    // ======================== GUARD ========================
    /**
     * Bills the upkeep, then reduces, then tells. Upkeep comes first so the blow that empties the pool is
     * the blow that gets through.
     */
    private static void guarded(DefenceListener.Hit hit, Guard guard, @Nullable Perilous perilous)
    {
        float incoming = hit.damage().getAmount();
        Reactions r = guard.reactions();

        if (perilous != null && !perilous.guardable())
        {
            // Unguardable: the stance is not asked, nothing is billed, and the guard stays up.
            pierced(hit, perilous, r, incoming, 0f);
            return;
        }
        if (perilous != null && perilous.breaks())
        {
            // The wrong answer, not an empty bar: outranks the upkeep.
            broke(hit, guard);
            pierced(hit, perilous, r, incoming, 0f);
            return;
        }
        if (guard.costPerHit() > 0f && !spend(hit.commands(), hit.defender(), guard.stat(), guard.costPerHit()))
        {
            broke(hit, guard);
            return;
        }

        // The pierced share is set aside and added back, never scaled, so every Mode behaves.
        float through = perilous != null ? incoming * perilous.pierce() : 0f;
        float answerable = incoming - through;
        float kept = guard.apply(answerable);
        for (DefenceListener l : CombatStatuses.listeners()) kept = Math.clamp(l.guarded(hit, guard, answerable, kept), 0f, answerable);
        float landed = kept + through;
        hit.damage().setAmount(landed);
        float removed = incoming - landed;

        for (DefenceListener l : CombatStatuses.listeners()) l.blocked(hit, guard, removed);
        if (through > 0f) pierced(hit, perilous, r, through, removed);
        Reactions.run(r.onBlock(), hit.store(), hit.commands(), hit.defender(), hit.attacker(), r.abilityIndex(),
            landed, removed, 0f, hit.angle());
    }

    /** The guard comes down now and the blow lands whole. */
    private static void broke(DefenceListener.Hit hit, Guard guard)
    {
        hit.commands().tryRemoveComponent(hit.defender(), CombatStatuses.GUARD.componentType());
        for (DefenceListener l : CombatStatuses.listeners()) l.broke(hit, guard);
        Reactions r = guard.reactions();
        Reactions.run(r.onBreak(), hit.store(), hit.commands(), hit.defender(), hit.attacker(), r.abilityIndex(),
            hit.damage().getAmount(), 0f, 0f, hit.angle());
    }

    /** A perilous blow beat a defence that was up. Never for an undefended hit. */
    private static void pierced(DefenceListener.Hit hit, @Nullable Perilous perilous, Reactions r, float landed, float removed)
    {
        if (perilous != null) for (DefenceListener l : CombatStatuses.listeners()) l.pierced(hit, perilous, landed, removed);
        Reactions.run(r.onPierced(), hit.store(), hit.commands(), hit.defender(), hit.attacker(), r.abilityIndex(),
            landed, removed, 0f, hit.angle());
    }

    /** Spends {@code cost}, or answers false leaving the pool alone. No pool, or no such stat, guards for free (NPCs). */
    private static boolean spend(ComponentAccessor<EntityStore> access, Ref<EntityStore> defender, int stat, float cost)
    {
        if (stat < 0) return true;
        EntityStatMap stats = access.getComponent(defender, EntityStatMap.getComponentType());
        if (stats == null) return true;
        EntityStatValue value = stats.get(stat);
        if (value == null) return true;
        if (value.get() < cost) return false;
        stats.subtractStatValue(stat, cost);
        return true;
    }

    // ======================== GEOMETRY ========================
    @Nullable
    static Ref<EntityStore> attackerOf(Damage damage)
    {
        if (!(damage.getSource() instanceof Damage.EntitySource source)) return null;
        Ref<EntityStore> ref = source.getRef();
        return ref != null && ref.isValid() ? ref : null;
    }

    /**
     * Degrees between where the defender faces and where the attacker stands, flat. 180 for a hit with
     * no attacker to face (outside every arc). Facing is the head's yaw through the engine's own
     * {@code setYawPitch} (as Ability7 aims), then a dot product, which has no sign convention to get
     * wrong.
     */
    static float angleBetween(ComponentAccessor<EntityStore> access, Ref<EntityStore> defender, @Nullable Ref<EntityStore> attacker)
    {
        if (attacker == null || !attacker.isValid()) return 180f;
        TransformComponent from = access.getComponent(defender, TransformComponent.getComponentType());
        TransformComponent to = access.getComponent(attacker, TransformComponent.getComponentType());
        if (from == null || to == null) return 180f;

        HeadRotation head = access.getComponent(defender, HeadRotation.getComponentType());
        Rotation3f rot = head != null ? head.getRotation() : from.getRotation();
        if (rot == null || Float.isNaN(rot.yaw())) return 180f;
        Vector3d facing = Vector3dUtil.setYawPitch(rot.yaw(), 0.0, new Vector3d());
        if (facing.lengthSquared() < MIN_FACING_SQ) return 180f;

        double dx = to.getPosition().x - from.getPosition().x;
        double dz = to.getPosition().z - from.getPosition().z;
        double length = Math.sqrt(dx * dx + dz * dz);
        // Standing inside each other counts as ahead.
        if (length < 1.0e-6) return 0f;
        double flat = Math.sqrt(facing.x * facing.x + facing.z * facing.z);
        double cos = (dx * facing.x + dz * facing.z) / (length * flat);
        return (float) Math.toDegrees(Math.acos(Math.clamp(cos, -1.0, 1.0)));
    }
}
