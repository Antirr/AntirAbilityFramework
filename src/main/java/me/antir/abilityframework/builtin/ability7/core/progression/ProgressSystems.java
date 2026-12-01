package me.antir.abilityframework.builtin.ability7.core.progression;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.SystemGroup;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageEventSystem;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageModule;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathSystems;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatValue;
import com.hypixel.hytale.server.core.modules.entitystats.asset.DefaultEntityStatTypes;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.component.AbilityProgress;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.component.OwnedRoster;
import me.antir.abilityframework.builtin.ability7.runtime.A7DamageSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * The moments play feeds progression, each a thin system handing off to {@link Progression}.
 *
 * <ul>
 *     <li>{@link Hits} and {@link Taken}: in the engine's inspect group, so only damage that landed counts.
 *     Pays {@code Dealt} to the ability that dealt it and records the sighting; pays {@code Damaged} to the
 *     victim's and notes that someone else hurt it (the near-death rule's "caused by another").</li>
 *     <li>{@link Kills} and {@link Died}: a kill is the engine adding {@link DeathComponent}; its source
 *     names the ability.</li>
 *     <li>{@link Tick}: per player, sends throttled experience toasts, keeps the near-death watch and
 *     sweeps the untriggered unlock gates now and then.</li>
 * </ul>
 */
public final class ProgressSystems
{
    private ProgressSystems() {}

    // ======================== HITS ========================
    // Each moment is split by side: the victim's half queries the progress holders, so a mob hitting a
    // mob never reaches it; the attacker's half has to see any victim (a kill on a mob pays), so it
    // answers to Query.any() and leaves at once unless the hit came from an ability.
    @Nullable
    private static Ref<EntityStore> attacker(Damage damage)
    {
        Ref<EntityStore> attacker = damage.getSource() instanceof Damage.EntitySource es ? es.getRef() : null;
        return attacker != null && attacker.isValid() ? attacker : null;
    }

    /** The victim's side: {@code Damaged} to its abilities, and who hurt it for the near-death rule. */
    public static final class Taken extends DamageEventSystem
    {
        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return Ability7.progressType();
        }

        @Override
        public SystemGroup<EntityStore> getGroup() {
            return DamageModule.get().getInspectDamageGroup();
        }

        @Override
        public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
        {
            if (damage.isCancelled() || damage.getAmount() <= 0f) return;
            AbilityProgress progress = chunk.getComponent(index, Ability7.progressType());
            if (progress == null) return;
            Ref<EntityStore> victim = chunk.getReferenceTo(index);
            Ref<EntityStore> attacker = attacker(damage);
            if (attacker != null && !OwnedRoster.same(attacker, victim) && !Progression.ownedBy(commandBuffer, attacker, victim))
                progress.harmedByOtherTick = store.getExternalData().getWorld().getTick();
            AbilitySet victimSet = commandBuffer.getComponent(victim, Ability7.abilitySetType());
            if (victimSet != null) Progression.tapAll(store, commandBuffer, victim, victimSet, XpKinds.DAMAGED, damage.getAmount());
        }
    }

    /** The attacker's side: {@code Dealt} to the ability that dealt it, and the sighting. */
    public static final class Hits extends DamageEventSystem
    {
        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return Query.any();
        }

        @Override
        public SystemGroup<EntityStore> getGroup() {
            return DamageModule.get().getInspectDamageGroup();
        }

        @Override
        public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
        {
            if (!(damage.getSource() instanceof A7DamageSource source) || source.abilityIndex() < 0) return;
            if (damage.isCancelled() || damage.getAmount() <= 0f) return;
            Ref<EntityStore> attacker = attacker(damage);
            if (attacker == null) return;
            Ref<EntityStore> victim = chunk.getReferenceTo(index);
            int ability = source.abilityIndex();
            AbilitySet set = commandBuffer.getComponent(attacker, Ability7.abilitySetType());
            int slot = set != null ? set.slotOf(ability) : -1;
            if (slot >= 0) Progression.tap(store, commandBuffer, attacker, set, slot, XpKinds.DEALT, damage.getAmount());
            Progression.witnessedBy(store, commandBuffer, victim, attacker, ability);
        }
    }

    // ======================== KILLS ========================
    /** A progress holder's death ends its near-death watch. */
    public static final class Died extends DeathSystems.OnDeathSystem
    {
        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return Ability7.progressType();
        }

        @Override
        public void onComponentAdded(@Nonnull Ref<EntityStore> ref, @Nonnull DeathComponent death, @Nonnull Store<EntityStore> store,
                                     @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            AbilityProgress progress = commandBuffer.getComponent(ref, Ability7.progressType());
            if (progress != null) progress.clearBrush();
        }
    }

    /** The killer's side: {@code Killed} to the ability whose hit was fatal. */
    public static final class Kills extends DeathSystems.OnDeathSystem
    {
        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return Query.any();
        }

        @Override
        public void onComponentAdded(@Nonnull Ref<EntityStore> ref, @Nonnull DeathComponent death, @Nonnull Store<EntityStore> store,
                                     @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            Damage fatal = death.getDeathInfo();
            if (fatal == null || !(fatal.getSource() instanceof A7DamageSource source) || source.abilityIndex() < 0) return;
            Ref<EntityStore> killer = source.getRef();
            if (!killer.isValid() || OwnedRoster.same(killer, ref)) return;
            AbilitySet set = commandBuffer.getComponent(killer, Ability7.abilitySetType());
            int slot = set != null ? set.slotOf(source.abilityIndex()) : -1;
            if (slot >= 0) Progression.tap(store, commandBuffer, killer, set, slot, XpKinds.KILLED, fatal.getAmount());
        }
    }

    // ======================== PER PLAYER ========================
    public static final class Tick extends EntityTickingSystem<EntityStore>
    {
        /** The near-death watch looks at health this often (ticks); a brush lasts seconds. */
        private static final int WATCH_EVERY = 5;

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return Ability7.progressType();
        }

        @Override
        public void tick(float dt, int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                         @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            AbilityProgress progress = chunk.getComponent(index, Ability7.progressType());
            if (progress == null) return;
            Ref<EntityStore> ref = chunk.getReferenceTo(index);
            long now = store.getExternalData().getWorld().getTick();
            int tps = Math.max(1, store.getExternalData().getWorld().getTps());

            AbilitySet set = commandBuffer.getComponent(ref, Ability7.abilitySetType());
            if (set != null)
            {
                for (int i = 0; i < set.count(); i++) ProgressNotices.flushXp(commandBuffer, ref, set.get(i), now, tps);
            }

            if ((now + ref.getIndex()) % WATCH_EVERY == 0) watchNearDeath(store, commandBuffer, ref, progress, now, tps);

            float sweep = Ability7.config().progression().unlockSweepSeconds();
            if (sweep > 0f && now >= progress.nextSweepTick)
            {
                long every = Math.max(1L, Math.round(sweep * tps));
                boolean first = progress.nextSweepTick == 0L;
                // The first wait is spread over the interval so players do not all sweep on one tick.
                progress.nextSweepTick = now + (first ? 1 + ref.getIndex() % every : every);
                if (!first) Unlocks.check(store, commandBuffer, ref, null);
            }
        }

        /**
         * Near death = health at or under {@code Below} for {@code Seconds}; climbing back to
         * {@code Recover} after that raises {@link Progression#NEAR_DEATH}. With {@code NeedsAttacker}
         * the fall must have had another entity behind it (a hit within {@code AttackerWindow} before,
         * or any hit while down there). Dying ends the watch.
         */
        private static void watchNearDeath(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref,
                                           AbilityProgress p, long now, int tps)
        {
            if (commandBuffer.getComponent(ref, DeathComponent.getComponentType()) != null)
            {
                p.clearBrush();
                return;
            }
            EntityStatMap stats = commandBuffer.getComponent(ref, EntityStatMap.getComponentType());
            EntityStatValue hp = stats != null ? stats.get(DefaultEntityStatTypes.getHealth()) : null;
            if (hp == null || hp.getMax() <= 0f) return;
            float ratio = hp.get() / hp.getMax();
            ProgressionConfig.NearDeath rule = Ability7.config().progression().nearDeath();

            if (ratio <= rule.below())
            {
                if (p.lowSinceTick < 0L)
                {
                    p.lowSinceTick = now;
                    p.lowByOther = p.harmedByOtherTick > 0L && now - p.harmedByOtherTick <= Math.round(rule.attackerWindow() * tps);
                }
                else if (p.harmedByOtherTick >= p.lowSinceTick) p.lowByOther = true;
                if (!p.brushed && now - p.lowSinceTick >= Math.round(rule.seconds() * tps)) p.brushed = true;
                return;
            }
            if (p.lowSinceTick < 0L) return;
            if (!p.brushed)
            {
                // Healed out before it lasted: not a brush with death.
                p.clearBrush();
                return;
            }
            if (ratio < rule.recover()) return;
            boolean counts = p.lowByOther || !rule.needsAttacker();
            p.clearBrush();
            if (counts) Progression.trigger(store, commandBuffer, ref, Progression.NEAR_DEATH);
        }
    }
}
