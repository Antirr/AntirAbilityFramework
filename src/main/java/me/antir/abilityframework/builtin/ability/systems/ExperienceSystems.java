package me.antir.abilityframework.builtin.ability.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.SystemGroup;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageEventSystem;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageModule;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathSystems;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructEntity;
import me.antir.abilityframework.builtin.ability.data.cast.AbilitySource;
import me.antir.abilityframework.builtin.ability.data.leveling.Progression;
import me.antir.abilityframework.builtin.ability.data.leveling.XpKinds;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * The moments the framework raises experience at, one thin system per moment. Each hands the moment to
 * {@link Progression#earn} and knows nothing about curves or levels.
 *
 * <ul>
 * <li>The damage pair runs in the engine's INSPECT group (after {@code ApplyDamage}), so cancelled and
 *     reduced hits are already final.</li>
 * <li>{@link Progression#anyDeclares} is a static check, so undeclared kinds cost one branch.</li>
 * </ul>
 */
public final class ExperienceSystems
{
    private ExperienceSystems() {}

    public static void register(@Nonnull ComponentRegistryProxy<EntityStore> entityRegistry)
    {
        entityRegistry.registerSystem(new Dealt());
        entityRegistry.registerSystem(new Damaged());
        entityRegistry.registerSystem(new Died());
    }

    // ======================== DAMAGE ========================
    /** The attacker's abilities earn from a hit they landed. */
    public static final class Dealt extends DamageEventSystem
    {
        /** Every entity: the event is keyed on the victim, but the earner is the attacker. */
        private static final Query<EntityStore> QUERY = Query.any();

        @Nullable
        @Override
        public Query<EntityStore> getQuery() {
            return QUERY;
        }

        @Override
        public SystemGroup<EntityStore> getGroup() {
            return DamageModule.get().getInspectDamageGroup();
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
        {
            if (!Progression.anyDeclares(XpKinds.DEALT) || !landed(damage)) return;

            attributed(commandBuffer, damage, XpKinds.DEALT, damage.getAmount(),
                store.getExternalData().getWorld().getTick(), store.getExternalData().getWorld().getTps());
        }
    }

    /**
     * The victim's abilities earn from a hit they took. Every declaring ability earns (a hit taken names
     * none), so a {@code Damaged} tap cannot ask for {@code "By": "This"}.
     */
    public static final class Damaged extends DamageEventSystem
    {
        private static final Query<EntityStore> QUERY = Query.any();

        @Nullable
        @Override
        public Query<EntityStore> getQuery() {
            return QUERY;
        }

        @Override
        public SystemGroup<EntityStore> getGroup() {
            return DamageModule.get().getInspectDamageGroup();
        }

        @Override
        public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                           @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
        {
            if (!Progression.anyDeclares(XpKinds.DAMAGED) || !landed(damage)) return;

            Progression.earn(commandBuffer, chunk.getReferenceTo(entityIdx),
                store.getExternalData().getWorld().getTick(), store.getExternalData().getWorld().getTps(),
                XpKinds.DAMAGED, null, damage.getAmount());
        }
    }

    // ======================== DEATH ========================
    /**
     * The corpse's abilities hear {@code Died} and the killer's hear {@code Killed}. A death system
     * (like {@link DynamicMarkerSystems.Died}): a kill is the engine adding {@link DeathComponent}, not a
     * health guess.
     */
    public static final class Died extends DeathSystems.OnDeathSystem
    {
        private static final Query<EntityStore> QUERY = Query.any();

        @Nonnull
        @Override
        public Query<EntityStore> getQuery() {
            return QUERY;
        }

        @Override
        public void onComponentAdded(@Nonnull Ref<EntityStore> ref, @Nonnull DeathComponent death,
                                     @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer)
        {
            boolean died = Progression.anyDeclares(XpKinds.DIED);
            boolean killed = Progression.anyDeclares(XpKinds.KILLED);
            if (!died && !killed) return;

            long tick = store.getExternalData().getWorld().getTick();
            int tps = store.getExternalData().getWorld().getTps();
            Damage fatal = death.getDeathInfo();

            // Flat per death, not scaled by the killing blow.
            if (died) Progression.earn(commandBuffer, ref, tick, tps, XpKinds.DIED, null, 1.0f);
            if (killed && fatal != null) attributed(commandBuffer, fatal, XpKinds.KILLED, 1.0f, tick, tps);
        }
    }

    // ======================== SHARED ========================
    /** A hit that actually moved health. */
    private static boolean landed(Damage damage) {
        return !damage.isCancelled() && damage.getAmount() > 0.0f;
    }

    /**
     * Pays a moment to whoever caused it and the ability that did ({@link AbilitySource}). A hit with no
     * cast behind it attributes to no ability (seen only by {@code "By": "Any"}). A construct redirects
     * to its owner and the ability that summoned it.
     */
    private static void attributed(ComponentAccessor<EntityStore> access, Damage damage, int kind,
                                   float magnitude, long tick, int tps)
    {
        Ref<EntityStore> earner = DynamicMarkerSystems.attackerOf(damage);
        if (earner == null) return;

        AbilityKey ability = damage.getSource() instanceof AbilitySource cast ? cast.getAbilityKey() : null;

        ConstructEntity construct = access.getComponent(earner, ConstructEntity.getComponentType());
        if (construct != null)
        {
            // A gone owner earns nothing; a construct has no library of its own.
            if (construct.owner == null || !construct.owner.isValid()) return;

            earner = construct.owner;
            ability = construct.sourceAbility;
        }

        Progression.earn(access, earner, tick, tps, kind, ability, magnitude);
    }
}
