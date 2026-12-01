package me.antir.abilityframework.builtin.ability3.component.construct.behaviors;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.component.construct.BehaviorRegistry;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.component.construct.TameData;

/**
 * The spawned summon's handle to its own {@link TameData} relationship instance — the NPC-side
 * consumer of the extension. Attached at spawn ({@code SummonSpawner}) with the summonable's
 * ability id, so a system ticking the NPC reads "its" data in a few component hops:
 * self → owner ({@link Construct#owner}) → owner's {@link AbilityData} → {@code "<id>=Taming"}.
 *
 * <p>Deliberately a READ-THROUGH, never a copy: the owner's entry is the single source of truth,
 * so xp/bond a pet earns mid-fight lands directly on the caster's persisted data (survives
 * despawn, resummon, relog) and a steal/forget takes effect on the live pet immediately. The
 * returned entry is the LIVE owner object — mutate its fields freely (in-place writes to an
 * existing component, safe on the world thread). TRANSIENT like the other behaviors; after a
 * reload {@link TameData#ownerEntry} recovers everything from the persisted {@link Construct}.
 */
public class TamedSummonBehavior implements ConstructBehavior
{
    /** The summonable's ability id (the {@link TameData} entry key); stamped at spawn. */
    private String abilityId = "";

    @SuppressWarnings("unchecked")
    public static ComponentType<EntityStore, TamedSummonBehavior> componentType() {
        return (ComponentType<EntityStore, TamedSummonBehavior>) BehaviorRegistry.typeOf(TamedSummonBehavior.class);
    }

    /** Spawn-time wiring. */
    public void init(String abilityId) {
        this.abilityId = abilityId != null ? abilityId : "";
    }

    /**
     * This summon's relationship entry off its owner's store, or null (owner gone / no data / no
     * entry). Falls back to the persisted {@link Construct} ability id if the behavior was rebuilt
     * without {@link #init} (post-reload).
     */
    public TameData entry(Store<EntityStore> store, Ref<EntityStore> self)
    {
        Construct tag = store.getComponent(self, Construct.getComponentType());
        if (tag == null) return null;
        String id = !abilityId.isEmpty() ? abilityId : tag.abilityId;
        if (id.isEmpty()) return null;
        return AbilityData.getExtension(store, tag.owner(store), id, TameData.class);
    }

    /** Grows this summon's xp on the owner's instance; a no-op while the relationship doesn't exist. */
    public void addXp(Store<EntityStore> store, Ref<EntityStore> self, double delta)
    {
        TameData entry = entry(store, self);
        if (entry != null) entry.xp += delta;
    }

    @Override
    public Component<EntityStore> clone()
    {
        TamedSummonBehavior copy = new TamedSummonBehavior();
        copy.abilityId = abilityId;
        return copy;
    }
}
