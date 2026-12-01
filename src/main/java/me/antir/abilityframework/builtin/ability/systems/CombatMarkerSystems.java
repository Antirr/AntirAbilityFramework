package me.antir.abilityframework.builtin.ability.systems;

import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.SystemGroup;
import com.hypixel.hytale.component.dependency.Dependency;
import com.hypixel.hytale.component.dependency.Order;
import com.hypixel.hytale.component.dependency.SystemDependency;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageEventSystem;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageModule;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatValue;
import com.hypixel.hytale.server.core.modules.entitystats.asset.EntityStatType;
import me.antir.abilityframework.builtin.ability.api.combat.GuardModifiers;
import me.antir.abilityframework.builtin.ability.api.combat.ParryModifiers;
import me.antir.abilityframework.builtin.ability.components.markers.combat.Guard;
import me.antir.abilityframework.builtin.ability.components.markers.combat.Parry;
import me.antir.abilityframework.builtin.ability.components.markers.combat.Perilous;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerDef;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerDefs;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerSignal;
import me.antir.abilityframework.builtin.ability.data.marker.Marks;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Set;

/**
 * What {@link Parry}, {@link Guard} and {@link Perilous} do to a hit. One system, so the precedence
 * (deflected, guarded, pierced, or none) is one if/else that cannot come apart.
 *
 * <ul>
 * <li>Order: {@link Perilous} decides whether either defence is consulted; a parry beats a guard. A
 *     window that does not claim the hit (expired, off-arc, refused) must fall through to the guard:
 *     expired windows linger up to ten ticks before the sweep removes them, and opening a window and a
 *     guard in one move relies on it.</li>
 * <li>In the engine's filter group, so a parry cancels before {@code ApplyDamage} and later systems see
 *     the guard's reduction.</li>
 * <li>The sole authority on guard reduction. Hosts adjust it through
 *     {@link me.antir.abilityframework.builtin.ability.api.combat.GuardModifier}, never a second
 *     reduction on the side (two halvings compose to a quarter).</li>
 * <li>Feedback is authored: a guarded blow raises {@code Blocked} (or {@code GuardBroken}) on the
 *     defender, a deflect raises {@code Parried}, a perilous blow beating a raised defence raises
 *     {@code Pierced}; the attacker is seeded as target, {@code $Signal.Amount} is what got through (or
 *     was stopped), {@code $Signal.Removed} what was stopped, {@code $Signal.Timing} the read quality.
 *     Posture effects go through
 *     {@link me.antir.abilityframework.builtin.ability.api.combat.ParryModifier}.</li>
 * </ul>
 */
public final class CombatMarkerSystems
{
    private CombatMarkerSystems() {}

    public static void register(@Nonnull ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        entityRegistry.registerSystem(new Defend());
        entityRegistry.registerSystem(new DrawStances());
    }

    /** Parry first, then guard, then nothing. Both marks are fetched by lookup. */
    public static final class Defend extends DamageEventSystem
    {
        /**
         * Every entity rather than an archetype on either mark: a mark placed this tick is only queued,
         * and a guard raised and hit in the same tick must still count (as {@code DynamicMarkerSystems.Damaged}).
         */
        private static final Query<EntityStore> QUERY = Query.any();

        /** After the authored marks, so a guard reduces what actually arrived and a parry's cancel is last. */
        private static final Set<Dependency<EntityStore>> DEPENDENCIES =
            Set.of(new SystemDependency<>(Order.AFTER, DynamicMarkerSystems.Damaged.class));

        @Nullable
        @Override
        public Query<EntityStore> getQuery() {
            return QUERY;
        }

        @Nonnull
        @Override
        public Set<Dependency<EntityStore>> getDependencies() {
            return DEPENDENCIES;
        }

        @Override
        public SystemGroup<EntityStore> getGroup() {
            return DamageModule.get().getFilterDamageGroup();
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
        {
            if (damage.isCancelled()) return;

            Ref<EntityStore> defender = chunk.getReferenceTo(entityIdx);
            long tick = store.getExternalData().getWorld().getTick();
            int tps = store.getExternalData().getWorld().getTps();

            Parry parry = commandBuffer.getComponent(defender, Parry.getComponentType());
            // Fetched unconditionally: a window that does not claim the hit must hand it to the
            // stance (see class doc).
            Guard guard = commandBuffer.getComponent(defender, Guard.getComponentType());

            // Before the early return, so silence here means Defend was not reached at all.
            if (CombatMarkerDebug.enabled())
            {
                CombatMarkerDebug.log("defend ENTER tick=" + tick
                    + " dmg=" + String.format("%.2f", damage.getAmount())
                    + " parry=" + (parry == null ? "ABSENT" : "present")
                    + " guard=" + (guard == null ? "ABSENT" : "present"));
            }

            if (parry == null && guard == null) return;

            Ref<EntityStore> attacker = DynamicMarkerSystems.attackerOf(damage);
            float angle = DynamicMarkerSystems.angleBetween(store, defender, attacker);

            // What the attacker is throwing decides whether either defence is consulted.
            Perilous perilous = attacker != null && attacker.isValid()
                ? commandBuffer.getComponent(attacker, Perilous.getComponentType()) : null;
            if (perilous != null && perilous.expired(tick)) perilous = null;

            // Expiry read here, not left to the ten-tick sweep.
            boolean windowOpen = parry != null && !parry.expired(tick) && angle <= parry.angle();

            // Everything the branch below decides on, before it decides: each clause is a separate
            // way for a defence to silently not happen.
            if (CombatMarkerDebug.enabled())
            {
                // attacker=UNRESOLVED next to angle=180 names the fault: angleBetween answers 180 for an
                // unresolvable source, outside every arc. The bearing line prints the raw terms so a
                // wrong convention can be told from a wrong threshold in one observation.
                CombatMarkerDebug.log("  bearing " + DynamicMarkerSystems.bearingDebug(store, defender, attacker));
                CombatMarkerDebug.log("defend tick=" + tick + " angle=" + String.format("%.1f", angle)
                    + " attacker=" + (attacker == null ? "UNRESOLVED (source is not an EntitySource)" : "ok")
                    + " dmg=" + String.format("%.2f", damage.getAmount())
                    + " | parry=" + (parry == null ? "ABSENT"
                        : (parry.expired(tick) ? "EXPIRED(" + parry.expiryTick() + ")" : "live")
                            + " arc=" + parry.angle() + (windowOpen ? " -> OPEN" : " -> no"))
                    + " | guard=" + (guard == null ? "ABSENT"
                        : "live arc=" + guard.angle() + (angle <= guard.angle() ? " -> applies" : " -> off-arc"))
                    + " | perilous=" + (perilous == null ? "none" : perilous.toString()));
            }

            // Both wedges redrawn from where the defender is now, plus a line to the attacker.
            CombatMarkerDebug.drawHit(store, defender, attacker, guard, parry, tick);

            // A raised defence already beaten by a perilous blow. Carried so one hit raises Pierced
            // once (two raises would charge a host's posture meter twice).
            boolean beaten = false;

            if (windowOpen)
            {
                if (perilous != null && !perilous.parryable())
                {
                    // Unparryable: the window stays open and unconsumed (it was never tested), and the
                    // guard may still help.
                    beaten = true;
                }
                else if (ParryModifiers.isEmpty()
                    || ParryModifiers.parryable(store, commandBuffer, defender, attacker, damage, parry))
                {
                    parried(store, commandBuffer, defender, attacker, parry, damage, tick, tps, angle);
                    return;
                }
            }

            if (guard != null && angle <= guard.angle())
            {
                // The guard owns every Pierced raise from here on, including the window's.
                guarded(store, commandBuffer, defender, attacker, guard, perilous, damage, tick, tps, angle);
                return;
            }

            // A window was refused and no stance faced the blow: nothing else will announce it.
            if (beaten)
                pierced(store, commandBuffer, defender, attacker, perilous, damage, tick, tps, angle,
                    damage.getAmount(), 0.0f, true);
        }
    }

    /**
     * A guard answered a blow: bill it, mitigate it, announce it. Upkeep is charged before the
     * reduction, so the hit that empties the pool is the hit that gets through. Then
     * {@link Guard#apply}, then host {@link GuardModifiers modifiers} in order: one multiplier per hit.
     */
    private static void guarded(Store<EntityStore> store, CommandBuffer<EntityStore> commands,
                                Ref<EntityStore> defender, @Nullable Ref<EntityStore> attacker,
                                Guard guard, @Nullable Perilous perilous, Damage damage,
                                long tick, int tps, float angle)
    {
        float incoming = damage.getAmount();

        if (perilous != null && !perilous.guardable())
        {
            // Unguardable: the stance is not consulted, no upkeep billed, and the guard stays up.
            pierced(store, commands, defender, attacker, perilous, damage, tick, tps, angle, incoming, 0.0f, true);
            return;
        }

        if (perilous != null && perilous.breaks())
        {
            // Breaks outranks the upkeep pool: the wrong choice, not an empty bar.
            commands.tryRemoveComponent(defender, Guard.getComponentType());
            if (!GuardModifiers.isEmpty())
                GuardModifiers.broke(store, commands, defender, attacker, damage, guard);

            pierced(store, commands, defender, attacker, perilous, damage, tick, tps, angle, incoming, 0.0f, false);
            announce(store, commands, defender, attacker, damage, tick, tps, angle,
                MarkerSignal.GUARD_BROKEN, incoming, 0.0f);
            return;
        }

        if (guard.staminaPerHit() > 0.0f && !spend(commands, defender, guard.stat(), guard.staminaPerHit()))
        {
            // Guard break: the blow lands whole and the stance comes off now.
            commands.tryRemoveComponent(defender, Guard.getComponentType());
            if (!GuardModifiers.isEmpty())
                GuardModifiers.broke(store, commands, defender, attacker, damage, guard);

            announce(store, commands, defender, attacker, damage, tick, tps, angle,
                MarkerSignal.GUARD_BROKEN, incoming, 0.0f);
            return;
        }

        // The pierced share is set aside before the stance is consulted and added back after, rather
        // than scaling the result, so every Guard.Mode behaves (a Set-mode guard must not improve with
        // harder blows).
        float pierce = perilous != null ? perilous.pierce() : 0.0f;
        float through = incoming * pierce;
        float answerable = incoming - through;

        float guarded = guard.apply(answerable);
        if (!GuardModifiers.isEmpty())
            guarded = GuardModifiers.apply(store, commands, defender, attacker, damage, guard, answerable, guarded);
        guarded += through;

        damage.setAmount(guarded);

        float removed = incoming - guarded;
        if (!GuardModifiers.isEmpty())
            GuardModifiers.blocked(store, commands, defender, attacker, damage, guard, removed);

        // Here, after every way a hit reaching the stance can end up not blocked.
        CombatMarkerDebug.drawOutcome(store, defender, CombatMarkerDebug.OUTCOME_GUARDED);

        // Pierced and Blocked for one blow: they describe different shares of it.
        if (through > 0.0f)
            pierced(store, commands, defender, attacker, perilous, damage, tick, tps, angle, through, removed, false);

        announce(store, commands, defender, attacker, damage, tick, tps, angle,
            MarkerSignal.BLOCKED, guarded, removed);
    }

    /**
     * A perilous blow beat a defence that was up: tell the host, then whatever is authored. Never for an
     * undefended hit.
     */
    private static void pierced(Store<EntityStore> store, CommandBuffer<EntityStore> commands,
                                Ref<EntityStore> defender, @Nullable Ref<EntityStore> attacker,
                                @Nullable Perilous perilous, Damage damage, long tick, int tps,
                                float angle, float landed, float removed, boolean writeBack)
    {
        CombatMarkerDebug.drawOutcome(store, defender, CombatMarkerDebug.OUTCOME_PIERCED);

        if (perilous != null && !ParryModifiers.isEmpty())
            ParryModifiers.pierced(store, commands, defender, attacker, damage, perilous, landed, removed);

        announce(store, commands, defender, attacker, damage, tick, tps, angle,
            MarkerSignal.PIERCED, landed, removed, 0.0f, writeBack);
    }

    /**
     * Spends {@code cost} of a stat, or returns false leaving the pool untouched. No pool or unknown
     * stat blocks for free, so NPCs without stamina can still guard.
     */
    private static boolean spend(CommandBuffer<EntityStore> commands, Ref<EntityStore> defender, String stat, float cost)
    {
        EntityStatMap stats = commands.getComponent(defender, EntityStatMap.getComponentType());
        if (stats == null) return true;

        // Looked up per hit: an asset reload renumbers the stat map.
        int index = EntityStatType.getAssetMap() == null ? -1
            : EntityStatType.getAssetMap().getIndexOrDefault(stat, -1);
        if (index < 0) return true;

        EntityStatValue value = stats.get(index);
        if (value == null) return true;
        if (value.get() < cost) return false;

        stats.subtractStatValue(index, cost);
        return true;
    }

    /**
     * Raises the guard's signal on the defender and lets a reaction have the last word on the hit.
     * {@code listens} is asked first so an uninterested defender allocates nothing.
     */
    private static void announce(Store<EntityStore> store, CommandBuffer<EntityStore> commands,
                                 Ref<EntityStore> defender, @Nullable Ref<EntityStore> attacker,
                                 Damage damage, long tick, int tps, float angle,
                                 int signalId, float amount, float removed)
    {
        announce(store, commands, defender, attacker, damage, tick, tps, angle, signalId, amount, removed, 0.0f, true);
    }

    /**
     * As above, carrying the {@code Timing} read. {@code writeBack}: one blow can raise both
     * {@code Pierced} and {@code Blocked} with different {@code Amount} meanings, so only the last one
     * raised (whose Amount is the whole live hit) writes back onto the event.
     */
    private static void announce(Store<EntityStore> store, CommandBuffer<EntityStore> commands,
                                 Ref<EntityStore> defender, @Nullable Ref<EntityStore> attacker,
                                 Damage damage, long tick, int tps, float angle,
                                 int signalId, float amount, float removed, float timing, boolean writeBack)
    {
        if (!Marks.listens(commands, defender, tick, tps, signalId)) return;

        MarkerSignal.Signal signal = new MarkerSignal.Signal().reset(signalId, attacker, true);
        signal.set(MarkerSignal.AMOUNT, amount);
        signal.set(MarkerSignal.REMOVED, removed);
        signal.set(MarkerSignal.TIMING, timing);
        signal.set(MarkerSignal.CAUSE, damage.getDamageCauseIndex());
        signal.set(MarkerSignal.ANGLE, angle);
        signal.set(MarkerSignal.PROJECTILE, damage.getSource() instanceof Damage.ProjectileSource ? 1.0f : 0.0f);

        if (!Marks.raise(commands, defender, tick, tps, signal)) return;

        if (signal.cancelled)
        {
            damage.setCancelled(true);
            return;
        }

        if (!writeBack) return;

        float written = signal.get(MarkerSignal.AMOUNT);
        if (written != damage.getAmount()) damage.setAmount(Math.max(0.0f, written));
    }

    /**
     * A parry landed: the hit is called off and the attacker is left open. The window is removed
     * (unless it chains), so one window cannot parry a crowd.
     */
    private static void parried(Store<EntityStore> store, CommandBuffer<EntityStore> commands,
                                Ref<EntityStore> defender, @Nullable Ref<EntityStore> attacker,
                                Parry parry, Damage damage, long tick, int tps, float angle)
    {
        // Read before the window is chained or removed; both rewrite the clock.
        float timing = parry.timing(tick);
        float prevented = damage.getAmount();

        // The outcome, separate from the decision logged in Defend: a parry can cancel damage and still
        // leave the attacker untouched.
        if (CombatMarkerDebug.enabled())
        {
            CombatMarkerDebug.log("PARRIED prevented=" + String.format("%.2f", prevented)
                + " timing=" + String.format("%.2f", timing)
                + " attacker=" + (attacker == null ? "NONE (nothing to punish)" : "present")
                + " interruptAttacker=" + parry.interruptAttacker()
                + " exposes=" + (parry.exposes().isEmpty() ? "-" : parry.exposes())
                + " riposte=" + (parry.riposte().isEmpty() ? "-" : parry.riposte())
                + " modifiers=" + (ParryModifiers.isEmpty() ? "NONE REGISTERED" : "registered"));
        }

        CombatMarkerDebug.drawOutcome(store, defender, CombatMarkerDebug.OUTCOME_PARRIED);

        damage.setCancelled(true);

        // Grace keeps the window open briefly so one read answers the moment (two attackers on one
        // tick, split damage); without grace it is one hit (Uses: 1).
        if (!parry.chain(tick, tps)) commands.tryRemoveComponent(defender, Parry.getComponentType());

        // A landed parry forgives whatever was counting the misses.
        String clears = parry.clears();
        if (!clears.isEmpty()) Marks.remove(commands, defender, tick, MarkerDefs.id(clears));

        if (parry.interruptSelf()) AbilitySystems.interrupt(commands, defender, false);

        // Host arithmetic (posture) before the authored noise, so a Parried reaction reads the moved meter.
        if (!ParryModifiers.isEmpty())
            ParryModifiers.parried(store, commands, defender, attacker, damage, parry, prevented, timing);

        // The riposte goes last. A host consequence may deal damage attributed to the parrier (e.g. a
        // posture shatter); with the one-use amplifier already on, that damage would spend and amplify
        // it. Granting it last means only a blow the parrier throws can spend it.
        String riposte = parry.riposte();
        if (!riposte.isEmpty())
        {
            int riposteId = MarkerDefs.id(riposte);
            Marks.apply(commands, defender, tick, tps, riposteId, MarkerDefs.byId(riposteId),
                parry.riposteSeconds(), -1, 1, 0, attacker, null);
        }

        // Amount and Removed are both the whole hit. No write-back: the cancel is the point.
        announce(store, commands, defender, attacker, damage, tick, tps, angle,
            MarkerSignal.PARRIED, prevented, prevented, timing, false);

        if (attacker == null) return;

        if (parry.interruptAttacker()) AbilitySystems.interrupt(commands, attacker, false);

        String exposes = parry.exposes();
        if (exposes.isEmpty()) return;

        // Through the ordinary marker door, so what a parry leaves behind is authored.
        int markerId = MarkerDefs.id(exposes);
        MarkerDef def = MarkerDefs.byId(markerId);
        Marks.apply(commands, attacker, tick, tps, markerId, def, parry.exposeSeconds(), -1, 1, 0, defender, null);
    }

    // ======================== THE LIVE ARCS ========================
    /**
     * Paints the wedge every marked fighter is defending with (debug shapes), answering "is there an
     * arc and where does it point". Switch tested before anything is read.
     */
    public static final class DrawStances extends EntityTickingSystem<EntityStore>
    {
        /** Repaint interval: faster than the expiry sweep so the wedge keeps up with a strafing defender. */
        private static final int INTERVAL_TICKS = 4;

        /** Each painting's lifetime, longer than the interval so repaints do not flicker. */
        private static final float SECONDS = INTERVAL_TICKS / 20.0f + 0.1f;

        @Nonnull
        private final Query<EntityStore> query;

        public DrawStances()
        {
            // Either mark: seeing a fighter wearing only one of the two is the fault worth seeing.
            this.query = Query.or(Archetype.of(Guard.getComponentType()), Archetype.of(Parry.getComponentType()));
        }

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return query;
        }

        @Override
        public void tick(float deltaTime, int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk,
                         @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            if (!CombatMarkerDebug.shapes()) return;

            // Tick-derived and staggered by index; a per-system counter would scale with population.
            long tick = store.getExternalData().getWorld().getTick();
            if ((tick + entityIdx) % INTERVAL_TICKS != 0) return;

            CombatMarkerDebug.drawStance(store, chunk.getReferenceTo(entityIdx),
                chunk.getComponent(entityIdx, Guard.getComponentType()),
                chunk.getComponent(entityIdx, Parry.getComponentType()),
                tick, SECONDS);
        }
    }
}
