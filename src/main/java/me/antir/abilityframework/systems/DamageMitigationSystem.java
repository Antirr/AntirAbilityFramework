package me.antir.abilityframework.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.SystemGroup;
import com.hypixel.hytale.component.dependency.Dependency;
import com.hypixel.hytale.component.dependency.Order;
import com.hypixel.hytale.component.dependency.SystemGroupDependency;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageEventSystem;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageModule;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.data.combat.DamageChannel;
import me.antir.abilityframework.data.combat.DamageComposition;
import me.antir.abilityframework.data.combat.DamageProfile;

import javax.annotation.Nonnull;
import java.util.Set;

/**
 * Takes off what the defender's {@link DamageProfile} says they do not take, per PART.
 *
 * <p>The other half of the component {@link DamageCompositionSystem} has just finished composing. A
 * grant states both at once: reinforcement hardens the body and sharpens the fist, one source key,
 * one lifetime, and this is the end that reads the hardening.
 *
 * <h2>Why per part rather than per hit</h2>
 * A 20-point sword swing from a reinforced striker arrives as 14 Slashing and 6 CursedEnergy. A
 * fighter with 35% Physical resistance should end up taking 9.1 + 6, not 13. Every reducer that works
 * on {@code damage.getAmount()} alone gets the second answer, because the total is the one number
 * that has already forgotten what the hit was made of. Doing this here, on the composition, is the
 * only place the first answer is available.
 *
 * <p>A hit that never divided still works: it has one part by definition, the whole of it under its
 * own primary cause. Most content authors tags rather than amounts, so that is the ordinary path.
 * An untagged hit has no composition at all and is folded against the cause the engine gave it, so a
 * grant naming {@code Fall} reduces fall damage without anything having opted in.
 *
 * <h2>Why first in the filter group</h2>
 * Resistance is what the blow is worth when it ARRIVES, before any active defence reads it. A guard
 * that halves a hit should halve the resisted number, so the two compose to a quarter of the original
 * rather than racing to overwrite each other.
 *
 * <p>The edge that says so is declared on {@code DynamicMarkerSystems.Damaged} rather than here, and
 * it has to be: a {@code SystemDependency} is validated against the registry the moment its system
 * registers and THROWS on a target that is not there, so an edge may only point at a system certain
 * to exist. This one is registered by the plugin; the ability module that owns the reactions and the
 * guard is a sub-plugin somebody may switch off. {@code CombatMarkerSystems.Defend} follows
 * transitively, since it already declares itself after the reactions.
 *
 * <p>Everything downstream of this point works on the total, and the parts are left consistent with
 * it here so that a reader between the two stages is not lied to. A later reducer scaling only the
 * total does leave them apart, which is the state the damage path was already in before this existed.
 */
public final class DamageMitigationSystem extends DamageEventSystem
{
    /**
     * Every entity, and not an archetype on {@link DamageProfile}.
     *
     * <p>Same reason the guard system gives: a grant made THIS tick is queued rather than committed,
     * so an ability that raises a stance and is hit in the same tick would find the stance it just
     * raised had no say in the blow. {@link DamageProfile#of} reads through the pending attach.
     */
    private static final Query<EntityStore> QUERY = Query.any();

    private Set<Dependency<EntityStore>> dependencies;

    @Override
    public Query<EntityStore> getQuery() {
        return QUERY;
    }

    @Override
    public SystemGroup<EntityStore> getGroup() {
        return DamageModule.get().getFilterDamageGroup();
    }

    @Override
    public Set<Dependency<EntityStore>> getDependencies()
    {
        if (dependencies == null)
        {
            dependencies = Set.of(new SystemGroupDependency<>(Order.AFTER, DamageModule.get().getGatherDamageGroup()));
        }
        return dependencies;
    }

    @Override
    public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                       @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
    {
        if (damage.isCancelled()) return;

        float amount = damage.getAmount();
        if (amount <= 0.0f) return;

        Ref<EntityStore> defender = chunk.getReferenceTo(index);
        DamageProfile profile = DamageProfile.of(commandBuffer, defender);
        if (profile == null || !profile.hasMitigations()) return;

        DamageComposition composition = DamageComposition.on(damage);
        float reduced = composition != null
            ? profile.reduce(composition, amount)
            : profile.reduceAmount(amount, damage.getDamageCauseIndex(), DamageChannel.ABSENT);

        if (reduced != amount) damage.setAmount(Math.max(0.0f, reduced));
    }
}
