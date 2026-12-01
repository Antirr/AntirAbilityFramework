package me.antir.abilityframework.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.dependency.Dependency;
import com.hypixel.hytale.component.dependency.Order;
import com.hypixel.hytale.component.dependency.SystemDependency;
import com.hypixel.hytale.component.dependency.SystemGroupDependency;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageEventSystem;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageModule;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageSystems;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.data.combat.DamageModifiers;
import me.antir.abilityframework.data.combat.DamageTrace;

import javax.annotation.Nonnull;
import java.util.Set;

/**
 * Collapses the {@link DamageModifiers} accumulator into the event's final amount, deterministically
 * and in one place, just before the engine's {@link DamageSystems.ApplyDamage} subtracts it from
 * health.
 *
 * <p><b>Contract for contributors:</b> any system (in this plugin or a dependent one) that wants to
 * boost/reduce ability damage via the accumulator must declare
 * {@code new SystemDependency<>(Order.BEFORE, FoldDamageModifiersSystem.class)} so its
 * contribution is folded in. Systems that instead call {@code damage.setAmount(...)} directly are
 * unaffected and coexist fine — fold simply reads the current amount and applies the buckets.
 *
 * <p>Ordering: AFTER the engine's gather and filter damage groups, BEFORE
 * {@link DamageSystems.ApplyDamage}. Note this is deliberately <em>not</em> the inspect group:
 * {@code ApplyDamage} runs BEFORE inspect, so an inspect-group fold would land after health
 * subtraction and silently do nothing.
 *
 * <p>Dependencies are built lazily — {@link DamageModule#get()} is not safe to call from a static
 * initializer because this class may load before the engine module is initialized.
 */
public final class FoldDamageModifiersSystem extends DamageEventSystem
{
    private static final Query<EntityStore> QUERY = Query.any();

    private Set<Dependency<EntityStore>> dependencies;

    @Override
    public Query<EntityStore> getQuery() {
        return QUERY;
    }

    @Override
    public Set<Dependency<EntityStore>> getDependencies()
    {
        if (dependencies == null) {
            dependencies = Set.of(
                new SystemGroupDependency<>(Order.AFTER, DamageModule.get().getGatherDamageGroup()),
                new SystemGroupDependency<>(Order.AFTER, DamageModule.get().getFilterDamageGroup()),
                new SystemDependency<>(Order.BEFORE, DamageSystems.ApplyDamage.class));
        }
        return dependencies;
    }

    @Override
    public void handle(int entityIdx, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk, @Nonnull Store<EntityStore> store,
                       @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
    {
        if (damage.isCancelled()) return;
        // Only fold if something actually wrote an accumulator (don't allocate on plain hits).
        DamageModifiers mods = damage.getIfPresentMetaObject(DamageModifiers.KEY);
        if (mods == null) return;
        if (mods.flatBonus == 0f && mods.multiplier == 1f) return;
        float base = damage.getAmount();
        float folded = mods.apply(base);
        damage.setAmount(folded);
        DamageTrace.recordFold(damage, base, mods.flatBonus, mods.multiplier, folded);
    }
}
