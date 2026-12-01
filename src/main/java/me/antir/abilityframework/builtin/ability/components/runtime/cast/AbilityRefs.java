package me.antir.abilityframework.builtin.ability.components.runtime.cast;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.builtin.ability.data.cast.EntityRefs;
import me.antir.abilityframework.builtin.ability.data.cast.HeldRef;
import me.antir.abilityframework.builtin.ability.data.cast.SpawnedRefs;
import me.antir.abilityframework.data.Names;

import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * Every relationship an ability keeps with entities, by name. The row decides the meaning: a
 * {@link HeldRef} is one entity a new grab replaces, a {@link SpawnedRefs} an ordered group; both
 * answer {@link EntityRefs}.
 *
 * <ul>
 * <li>Not persisted: refs mean nothing after a restart.</li>
 * <li>Validity is checked on every read (each takes the tick), so a dead entity needs no hook.</li>
 * </ul>
 */
public final class AbilityRefs implements Component<EntityStore>
{
    /** Hold keys and spawn groups share one name space. */
    public static final Names KEYS = new Names("ability ref", 1 << 12);

    private static final int[] NO_INTS = new int[0];
    private static final EntityRefs[] NO_ROWS = new EntityRefs[0];

    private int[] keys = NO_INTS;
    private EntityRefs[] rows = NO_ROWS;
    private int count;

    public static ComponentType<EntityStore, AbilityRefs> getComponentType() {
        return AbilityModule.get().getAbilityRefsComponentType();
    }

    // ======================== READING ========================
    @Nullable
    public EntityRefs row(int key)
    {
        int at = indexOf(key);
        return at >= 0 ? this.rows[at] : null;
    }

    /** What {@code Tell} and {@code Held.X} read. Drops the row once nothing live is left in it. */
    @Nullable
    public Ref<EntityStore> get(int key, long tick)
    {
        int at = indexOf(key);
        if (at < 0) return null;

        Ref<EntityStore> found = this.rows[at].first(tick);
        if (this.rows[at].isEmpty()) drop(at);
        return found;
    }

    /** Live entities under a name; what a spawn cap counts. */
    public int count(int key, long tick)
    {
        EntityRefs row = row(key);
        return row != null ? row.count(tick) : 0;
    }

    /** What a cap evicts to make room. */
    @Nullable
    public Ref<EntityStore> oldest(int key, long tick)
    {
        EntityRefs row = row(key);
        return row != null ? row.oldest(tick) : null;
    }

    // ======================== WRITING ========================
    /** Holds one entity under a name; a group row under the same name is replaced wholesale. */
    public void hold(int key, @Nullable Ref<EntityStore> entity, long tick)
    {
        if (entity == null)
        {
            remove(key);
            return;
        }

        int at = indexOf(key);
        if (at < 0) append(key, new HeldRef(entity, tick));
        else if (this.rows[at] instanceof HeldRef held) held.hold(entity, tick);
        else this.rows[at] = new HeldRef(entity, tick);
    }

    /** Adds an entity to a group name; a hold row under the same name is replaced wholesale. */
    public void spawned(int key, @Nullable Ref<EntityStore> entity, long tick)
    {
        if (entity == null) return;

        int at = indexOf(key);
        if (at >= 0 && this.rows[at] instanceof SpawnedRefs group)
        {
            group.add(entity, tick);
            return;
        }

        SpawnedRefs fresh = new SpawnedRefs();
        fresh.add(entity, tick);
        if (at >= 0) this.rows[at] = fresh;
        else append(key, fresh);
    }

    /** @return whether a name was being used for anything */
    public boolean remove(int key)
    {
        int at = indexOf(key);
        if (at < 0) return false;
        drop(at);
        return true;
    }

    /** Forgets one entity wherever it is filed (used by eviction). */
    public void forget(@Nullable Ref<EntityStore> entity)
    {
        if (entity == null) return;

        for (int i = this.count - 1; i >= 0; i--)
        {
            if (!this.rows[i].forget(entity)) continue;
            if (this.rows[i].isEmpty()) drop(i);
        }
    }

    public boolean isEmpty() {
        return this.count == 0;
    }

    // ======================== INTERNAL ========================
    private int indexOf(int key)
    {
        for (int i = 0; i < this.count; i++)
        {
            if (this.keys[i] == key) return i;
        }
        return -1;
    }

    private void append(int key, EntityRefs row)
    {
        if (this.count == this.keys.length) grow();
        this.keys[this.count] = key;
        this.rows[this.count] = row;
        this.count++;
    }

    private void drop(int index)
    {
        int last = --this.count;
        this.keys[index] = this.keys[last];
        this.rows[index] = this.rows[last];
        this.rows[last] = null;
    }

    private void grow()
    {
        int width = Math.max(2, this.keys.length * 2);
        this.keys = Arrays.copyOf(this.keys, width);
        this.rows = Arrays.copyOf(this.rows, width);
    }

    @Override
    public Component<EntityStore> clone()
    {
        AbilityRefs copy = new AbilityRefs();
        copy.keys = this.keys.clone();
        copy.rows = new EntityRefs[this.rows.length];
        for (int i = 0; i < this.count; i++)
            copy.rows[i] = this.rows[i].copy();

        copy.count = this.count;
        return copy;
    }
}
