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
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageEventSystem;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageModule;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.itemExtension.data.ItemExtensions;
import me.antir.abilityframework.data.combat.InteractionDamageHandoff;
import me.antir.abilityframework.data.combat.DamageComposition;

import javax.annotation.Nonnull;
import java.util.Set;

/**
 * Puts the {@link DamageComposition} set on every hit that should have one, and settles its primary cause.
 *
 * <p>Three sources feed one set, and this is the only place they meet:
 * <ol>
 *   <li><b>the ability</b> — gen-4 {@code DealDamage} stamps its {@code "Types"} at build time, so
 *       the set is already on the event when this runs;</li>
 *   <li><b>the interaction</b> — {@code TypedDamageEntityInteraction} cannot reach its own events,
 *       so it arms {@link InteractionDamageHandoff} and this reads it back (see that class for why);</li>
 *   <li><b>the held weapon</b> — an item carrying a {@code "DamageTypes"} extension tags every swing
 *       made with it, ability or not.</li>
 * </ol>
 *
 * <p>They FUSE, lowest precedence last: the ability's set is on the event first and keeps its
 * {@code Primary} policy, the interaction unions in, the weapon unions in. That ordering is the
 * point — a fire-enchanted sword swung by an ice ability produces a hit tagged with all of it, and
 * whoever authored the most specific intent still decides what the number reads as.
 *
 * <h2>Why it is IN the gather group rather than after it</h2>
 * Tagging IS gathering — it assembles what the hit is made of, before anything filters it. Every
 * damage READER in the engine sits in the filter or inspect group (gather holds only the systems
 * that PRODUCE damage: fall, drowning, out-of-world), and the framework's own convention for a
 * content damage system is {@code AFTER gatherDamageGroup} — {@code GuardSystem},
 * {@code MeleeClashSystem}, {@code CombatContributionSystem}, {@code ItemDamageMetadataSystem} all
 * declare it. Being a MEMBER of gather therefore puts this ahead of every one of them, engine and
 * framework alike, which is the strongest "nothing reads an untagged hit" this side of
 * reimplementing the engine's own dispatch.
 *
 * <p>The explicit BEFORE-filter edge is kept anyway rather than leaned on transitively: the engine's
 * {@code DamageModule.OrderGatherFilter}, which is what otherwise orders the two groups, is marked
 * {@code @Deprecated} and is not something to depend on surviving an update.
 */
public final class DamageCompositionSystem extends DamageEventSystem
{
    private static final Query<EntityStore> QUERY = Query.any();

    private Set<Dependency<EntityStore>> dependencies;

    @Override
    public Query<EntityStore> getQuery() {
        return QUERY;
    }

    @Override
    public SystemGroup<EntityStore> getGroup() {
        return DamageModule.get().getGatherDamageGroup();
    }

    @Override
    public Set<Dependency<EntityStore>> getDependencies()
    {
        if (dependencies == null)
        {
            dependencies = Set.of(new SystemGroupDependency<>(Order.BEFORE, DamageModule.get().getFilterDamageGroup()));
        }
        return dependencies;
    }

    @Override
    public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                       @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
    {
        if (damage.isCancelled()) return;

        Damage.Source source = damage.getSource();
        Ref<EntityStore> attacker = source instanceof Damage.EntitySource entitySource ? entitySource.getRef() : null;

        // The interaction that swung, if this hit came out of one that authored tags.
        DamageComposition fromInteraction = InteractionDamageHandoff.forAttacker(attacker);
        if (fromInteraction != null)
        {
            fromInteraction.applyTo(damage);

            // And, when it named a CHANNEL, what the blow is worth as well as what it is. This is the
            // one damage path that cannot reach CastDamage.dispatch — the engine builds and invokes an
            // interaction's events inside a private method — so the composition an ability verb gets
            // at dispatch has to happen here instead, on an event that already exists. Being a member
            // of the gather group is what makes that safe: no reducer has seen the number yet.
            DamageComposition onEvent = DamageComposition.on(damage);
            if (onEvent != null)
                onEvent.composeFrom(damage, commandBuffer, attacker,
                    InteractionDamageHandoff.scaleFor(attacker));
        }

        // The weapon in hand. Resolved through ItemExtensions, which reads a per-stack override
        // first and then the item type's inline default up the Parent chain — so a whole family of
        // swords is tagged by one entry on the parent item and no stack needs writing.
        if (attacker != null && attacker.isValid())
        {
            ItemStack held = InventoryComponent.getItemInHand(commandBuffer, attacker);
            if (held != null)
            {
                DamageComposition fromItem = ItemExtensions.get(held, DamageComposition.KEYED_CODEC);
                if (fromItem != null) fromItem.applyTo(damage);
            }
        }

        // An untagged hit is left exactly as it was found: no set, and the cause the engine gave it.
        // That is what keeps this invisible to every hit nobody has opted in — fall damage, drowning,
        // a mob with no weapon and no ability.
    }
}
