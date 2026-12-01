package me.antir.abilityframework.builtin.ability3.combat.block;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.dependency.Dependency;
import com.hypixel.hytale.component.dependency.Order;
import com.hypixel.hytale.component.dependency.SystemDependency;
import com.hypixel.hytale.component.dependency.SystemGroupDependency;
import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.protocol.SoundCategory;
import com.hypixel.hytale.server.core.asset.type.soundevent.config.SoundEvent;
import com.hypixel.hytale.server.core.meta.MetaKey;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageEventSystem;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageModule;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageSystems;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatValue;
import com.hypixel.hytale.server.core.modules.entitystats.asset.EntityStatType;
import com.hypixel.hytale.server.core.universe.world.ParticleUtil;
import com.hypixel.hytale.server.core.universe.world.SoundUtil;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.core.vfx.Vfx;
import me.antir.abilityframework.data.combat.DamageModifiers;
import me.antir.abilityframework.data.combat.DamageTrace;
import me.antir.abilityframework.builtin.ability3.api.events.AbilitySignalEvent;
import me.antir.abilityframework.systems.FoldDamageModifiersSystem;
import me.antir.abilityframework.systems.ItemDamageMetadataSystem;
import me.antir.abilityframework.builtin.ability3.util.Facing;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.Set;

/**
 * The damage-path half of the {@code Guard} action: an entity hit arriving inside a raised guard's
 * frontal arc is mitigated, and one caught in the opening window is PARRIED.
 *
 * <p>This is the native {@code Wielding}/{@code AngledWielding} block rebuilt on the ability
 * pipeline, with the perfect-parry layer on top. The two differ in where the timing comes from:
 * mods that bolt parries onto the native block have to poll {@code getCurrentWielding()} every tick
 * to catch the rising edge and stamp a start time, and then need a block-spam cooldown so mashing
 * the key cannot chain windows. Here the guard channel already knows when it was raised, so the
 * window is just {@code tick <= parryEndTick} and it is spent by the hit it answers — mashing
 * re-raises the guard but each raise still buys exactly one parry.
 *
 * <p>Contributes into the {@link DamageModifiers} accumulator and never calls {@code setAmount},
 * so it composes with armour, resistances and amps regardless of registration order;
 * {@link FoldDamageModifiersSystem} lands the result.
 *
 * <p>Note that a fully-negated hit still reaches the interrupt system with a non-zero amount (Fold
 * runs later), so guard channels must author {@code "Interruptible": false} or the first blocked
 * hit drops the pose.
 *
 * <p><b>This system is the sole authority on what a raised guard removes.</b> A host mod that wants
 * a guard to be worth more or less for a particular defender registers a {@link GuardModifier}
 * rather than running its own reduction on the side — two systems each independently halving the
 * same hit multiply into a quarter, which reads as a bug to everyone including the person who wrote
 * the second one.
 */
public final class GuardSystem extends DamageEventSystem
{
    /**
     * Marks the retaliation damage a parry reflects, so it is never itself guarded — otherwise two
     * defenders parrying each other would recurse through {@code executeDamage} indefinitely.
     */
    public static final MetaKey<Reflected> REFLECTED = Damage.META_REGISTRY.registerMetaObject(d -> new Reflected());

    /** Marker payload for {@link #REFLECTED}; presence is the whole signal. */
    public static final class Reflected {}

    /** Smallest reflect that is worth dealing — a rounded-to-nothing hit reads as a bug. */
    private static final float MIN_REFLECT = 1.0f;

    private static int staminaIndex = Integer.MIN_VALUE;

    /**
     * Built lazily, NOT in a static initializer: {@link #init} is called during plugin setup to
     * register {@link #REFLECTED}, which happens well before {@code registerEntityRegistry} has
     * registered the GuardState component type — an {@code Archetype.of(null)} at class-init time
     * throws and takes the whole plugin down with it.
     */
    private Query<EntityStore> query;

    private Set<Dependency<EntityStore>> dependencies;

    /** Touch during plugin setup so {@link #REFLECTED} registers before any Damage is built. */
    public static void init() {}

    @Override
    public Query<EntityStore> getQuery()
    {
        if (query == null) query = Archetype.of(GuardState.getComponentType());
        return query;
    }

    @Override
    public Set<Dependency<EntityStore>> getDependencies()
    {
        if (dependencies == null)
        {
            dependencies = Set.of(
                new SystemGroupDependency<>(Order.AFTER, DamageModule.get().getGatherDamageGroup()),
                new SystemDependency<>(Order.AFTER, ItemDamageMetadataSystem.class),
                new SystemDependency<>(Order.BEFORE, FoldDamageModifiersSystem.class));
        }
        return dependencies;
    }

    @Override
    public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                       @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
    {
        if (damage.isCancelled() || damage.getAmount() <= 0.0f) return;
        // A parry's retaliation is unguardable by construction (see REFLECTED).
        if (damage.getIfPresentMetaObject(REFLECTED) != null) return;

        GuardState guard = chunk.getComponent(index, GuardState.getComponentType());
        if (guard == null) return;

        Ref<EntityStore> defender = chunk.getReferenceTo(index);
        long tick = store.getExternalData().getWorld().getTick();

        // Stranded guard (OnEnd never ran): drop it and let the hit through untouched.
        if (!guard.isActive(tick))
        {
            commandBuffer.tryRemoveComponent(defender, GuardState.getComponentType());
            return;
        }

        // Only entity hits can be caught by a raised weapon; falls, drowning and effects pass through.
        Damage.Source source = damage.getSource();
        Ref<EntityStore> attacker = source instanceof Damage.EntitySource entitySource ? entitySource.getRef() : null;
        if (attacker == null || !attacker.isValid()) return;

        // One alignment read serves both tests: the cone gate (is this even guarded) and the parry
        // window's off-axis shortening (how much of a READ was available at that angle).
        float alignment = Facing.alignment(commandBuffer, defender, attacker);
        if (guard.coneHalfAngleDeg < 180f && alignment < (float) Math.cos(Math.toRadians(guard.coneHalfAngleDeg))) return;

        if (guard.inParryWindow(tick, alignment)) parry(store, commandBuffer, defender, attacker, guard, damage);
        else block(store, commandBuffer, defender, attacker, guard, damage);
    }

    /**
     * The perfect parry: the window is spent, the hit is negated, and the attacker eats the
     * reflect. Deliberately free of stamina cost — a read that good should not also be taxed,
     * which is how the native guard treats its own {@code BlockedEffects} timing.
     */
    private static void parry(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                              Ref<EntityStore> defender, Ref<EntityStore> attacker,
                              GuardState guard, Damage damage)
    {
        guard.parryUsed = true;
        DamageTrace.multiply(damage, "Guard parry", guard.parryDamageMultiplier);

        if (guard.reflectPercent > 0.0f)
        {
            float amount = Math.max(MIN_REFLECT, damage.getInitialAmount() * guard.reflectPercent);
            Damage reflected = new Damage(new Damage.EntitySource(defender), damage.getDamageCauseIndex(), amount);
            reflected.getMetaObject(REFLECTED);
            DamageSystems.executeDamage(attacker, commandBuffer, reflected);
        }

        feedback(commandBuffer, defender, guard.parrySound, guard.parryParticle);
        signal(commandBuffer, defender, attacker, guard.parrySignal);
        if (!GuardModifiers.isEmpty()) GuardModifiers.parried(store, commandBuffer, defender, attacker, damage, guard);
    }

    /**
     * The sustained block: mitigate and drain. A defender who cannot pay the stamina takes the hit
     * unreduced and loses the guard — the guard break. The channel's own upkeep tick would drop it
     * a moment later anyway, but breaking here makes the broken hit itself land.
     */
    private static void block(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                              Ref<EntityStore> defender, Ref<EntityStore> attacker, GuardState guard, Damage damage)
    {
        if (guard.staminaPerHit > 0.0f && !paysStamina(commandBuffer, defender, guard.staminaPerHit))
        {
            commandBuffer.tryRemoveComponent(defender, GuardState.getComponentType());
            feedback(commandBuffer, defender, guard.breakSound, "");
            signal(commandBuffer, defender, attacker, guard.breakSignal);
            if (!GuardModifiers.isEmpty()) GuardModifiers.broke(store, commandBuffer, defender, attacker, damage, guard);
            if (DamageTrace.on()) DamageTrace.note(damage, "Guard block", "guard broken (no stamina) -> unreduced");
            return;
        }

        // The stance authored what a guard is worth; the host mod gets to say what THIS defender's
        // guard is worth against THIS hit — arm integrity, martial skill, attack kind. Nothing
        // registered leaves the authored number untouched.
        float multiplier = GuardModifiers.isEmpty() ? guard.damageMultiplier
                : GuardModifiers.apply(store, commandBuffer, defender, attacker, damage, guard, guard.damageMultiplier);

        DamageTrace.multiply(damage, "Guard block", multiplier);
        feedback(commandBuffer, defender, guard.blockSound, guard.blockParticle);
        signal(commandBuffer, defender, attacker, guard.blockSignal);
    }

    /** Spends {@code cost} stamina, or returns false leaving the pool untouched. */
    private static boolean paysStamina(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> defender, float cost)
    {
        EntityStatMap stats = commandBuffer.getComponent(defender, EntityStatMap.getComponentType());
        if (stats == null) return true; // no stamina pool = nothing to run dry

        int stamina = staminaIndex();
        if (stamina < 0) return true;

        EntityStatValue value = stats.get(stamina);
        if (value == null) return true;
        if (value.get() < cost) return false;

        stats.subtractStatValue(stamina, cost);
        return true;
    }

    /**
     * Fires {@code id} at the defender with the ATTACKER seeded as the reacting cast's target, so
     * an {@code OnSignal} move can counter, stagger or reward without any of that being hardcoded
     * here. The signal's data map carries no entity refs — the seed is how the attacker travels.
     */
    private static void signal(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> defender,
                               Ref<EntityStore> attacker, String id)
    {
        if (id.isEmpty()) return;
        commandBuffer.invoke(defender, new AbilitySignalEvent(id, Map.of(), attacker, null));
    }

    /** The native {@code BlockedEffects}: a sound and a particle burst at the defender. */
    private static void feedback(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> defender,
                                 String sound, String particle)
    {
        if (sound.isEmpty() && particle.isEmpty()) return;

        TransformComponent transform = commandBuffer.getComponent(defender, TransformComponent.getComponentType());
        if (transform == null) return;
        Vector3d position = new Vector3d(transform.getPosition());

        if (!sound.isEmpty())
        {
            int index = SoundEvent.getAssetMap().getIndexOrDefault(sound, Integer.MIN_VALUE);
            if (index != Integer.MIN_VALUE)
            {
                SoundUtil.playSoundEvent3d(index, SoundCategory.SFX, position.x, position.y, position.z,
                    1.0f, 1.0f, commandBuffer);
            }
        }

        if (!particle.isEmpty())
        {
            Vfx.spawnWorld(commandBuffer, null, new Vector3d(position.x, position.y + 1.0, position.z),
                particle, 0f, 0f, 0f, 1.0f, null, 0f, ParticleUtil.DEFAULT_PARTICLE_DISTANCE);
        }
    }

    private static int staminaIndex()
    {
        if (staminaIndex == Integer.MIN_VALUE)
            staminaIndex = EntityStatType.getAssetMap().getIndexOrDefault("Stamina", -1);
        return staminaIndex;
    }
}
