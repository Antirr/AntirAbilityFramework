package me.antir.abilityframework.systems;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.dependency.Dependency;
import com.hypixel.hytale.component.dependency.Order;
import com.hypixel.hytale.component.dependency.SystemDependency;
import com.hypixel.hytale.component.dependency.SystemGroupDependency;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageEventSystem;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageModule;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.data.combat.DamageMetadataItems;
import me.antir.abilityframework.data.combat.DamageModifiers;
import me.antir.abilityframework.data.combat.DamageTrace;
import me.antir.abilityframework.data.combat.IDamageMetadata;
import me.antir.abilityframework.builtin.itemExtension.data.ItemExtensions;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Set;

/**
 * Stamps a held weapon/tool's default {@link IDamageMetadata} onto its hits — the melee/engine-swing
 * counterpart to {@code DealDamageAction} authoring a descriptor on an ability hit. Runs in the
 * gather phase (before content readers and before {@link FoldDamageModifiersSystem}).
 *
 * <p>For each item-bound descriptor type ({@link DamageMetadataItems}), reads the attacker's
 * in-hand item via {@link ItemExtensions#get} — which resolves a per-stack override, then the item
 * type's inline {@code "Extensions"} default up the Parent chain. Only when that returns a value
 * (i.e. the item actually holds data for it) is the descriptor copied, stamped, and its numeric
 * {@link IDamageMetadata#contribute} folded in.
 *
 * <p>Fusion policy when an ability already authored a descriptor of the same type (stamped at build
 * time): by default the item default is {@link IDamageMetadata#mergeFrom fused} into it — the
 * ability wins on conflicts, the item adds what it can, and both numerics stack. An ability can opt
 * out with {@code "OverrideItemMetadata": true} on {@code DealDamage} (sets
 * {@link DamageMetadataItems#SUPPRESS}), in which case this system skips the hit entirely and the
 * descriptors are ability-only.
 */
public final class ItemDamageMetadataSystem extends DamageEventSystem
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
                new SystemDependency<>(Order.BEFORE, FoldDamageModifiersSystem.class));
        }
        return dependencies;
    }

    @Override
    public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                       @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull Damage damage)
    {
        if (damage.isCancelled()) return;

        List<KeyedCodec<? extends IDamageMetadata>> codecs = DamageMetadataItems.codecs();
        if (codecs.isEmpty()) return;

        // An ability that authored OverrideItemMetadata wants its hit to carry ONLY its own descriptors.
        if (Boolean.TRUE.equals(damage.getIfPresentMetaObject(DamageMetadataItems.SUPPRESS))) return;

        Damage.Source source = damage.getSource();
        Ref<EntityStore> attacker = source instanceof Damage.EntitySource entitySource ? entitySource.getRef() : null;
        if (attacker == null || !attacker.isValid()) return;

        Ref<EntityStore> victim = chunk.getReferenceTo(index);
        ItemStack held = InventoryComponent.getItemInHand(commandBuffer, attacker);
        if (held == null) return;

        DamageModifiers mods = null;
        for (KeyedCodec<? extends IDamageMetadata> codec : codecs)
        {
            IDamageMetadata fromItem = ItemExtensions.get(held, codec);
            if (fromItem == null) continue;                                  // item doesn't carry this descriptor

            if (mods == null) mods = damage.getMetaObject(DamageModifiers.KEY);
            float flatBefore = mods.flatBonus, multBefore = mods.multiplier, penBefore = mods.penetration;
            IDamageMetadata existing = damage.getIfPresentMetaObject(fromItem.key());
            if (existing != null)
            {
                // An ability already supplied a descriptor of this type: FUSE the item default into it
                // (the ability wins on conflicts; mergeFrom only reads the shared item flyweight). The
                // item's numerics still fold so they stack on top of the ability's.
                existing.mergeFrom(fromItem);
                fromItem.contribute(attacker, victim, mods);
            }
            else
            {
                // Pure melee: stamp a private copy (readers may mutate it) and fold its numerics.
                IDamageMetadata copy = fromItem.copy();
                IDamageMetadata.stamp(damage, copy);
                copy.contribute(attacker, victim, mods);
            }
            DamageTrace.recordDelta(damage, "item meta", fromItem, mods, flatBefore, multBefore, penBefore);
        }
    }
}
