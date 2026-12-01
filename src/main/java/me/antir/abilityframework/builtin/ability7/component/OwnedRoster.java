package me.antir.abilityframework.builtin.ability7.component;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.Ability7;

import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * On an owner: the entities it owns, in spawn order (D9). Caps, ReplaceOldest, GroupCount and
 * messaging are linear scans over a handful of entries.
 */
public final class OwnedRoster implements Component<EntityStore>
{
    @SuppressWarnings("unchecked")
    private Ref<EntityStore>[] refs = new Ref[8];
    private int[] groups = new int[8];
    private int count;

    public int count() {
        return count;
    }

    public Ref<EntityStore> ref(int i) {
        return refs[i];
    }

    public int group(int i) {
        return groups[i];
    }

    public void add(Ref<EntityStore> ref, int group)
    {
        if (count == refs.length)
        {
            refs = Arrays.copyOf(refs, count * 2);
            groups = Arrays.copyOf(groups, count * 2);
        }
        refs[count] = ref;
        groups[count] = group;
        count++;
    }

    public boolean contains(Ref<EntityStore> ref)
    {
        for (int i = 0; i < count; i++)
        {
            if (same(refs[i], ref)) return true;
        }
        return false;
    }

    public boolean remove(Ref<EntityStore> ref)
    {
        for (int i = 0; i < count; i++)
        {
            if (!same(refs[i], ref)) continue;
            System.arraycopy(refs, i + 1, refs, i, count - i - 1);
            System.arraycopy(groups, i + 1, groups, i, count - i - 1);
            refs[--count] = null;
            return true;
        }
        return false;
    }

    /** Drops refs whose entities are gone without telling us. */
    public void prune()
    {
        int w = 0;
        for (int i = 0; i < count; i++)
        {
            if (refs[i] == null || !refs[i].isValid()) continue;
            refs[w] = refs[i];
            groups[w] = groups[i];
            w++;
        }
        Arrays.fill(refs, w, count, null);
        count = w;
    }

    public int groupCount(int group)
    {
        int n = 0;
        for (int i = 0; i < count; i++)
        {
            if (groups[i] == group && refs[i].isValid()) n++;
        }
        return n;
    }

    /** Members of a group not already on their way out (an end pending counts as gone). */
    public int liveCount(int group, ComponentAccessor<EntityStore> access)
    {
        int n = 0;
        for (int i = 0; i < count; i++)
        {
            if (groups[i] == group && live(refs[i], access)) n++;
        }
        return n;
    }

    /** How many live members of {@code group} were spawned before {@code ref}, or -1 when it is not one of them. */
    public int liveRank(Ref<EntityStore> ref, int group, ComponentAccessor<EntityStore> access)
    {
        int n = 0;
        for (int i = 0; i < count; i++)
        {
            if (groups[i] != group || !live(refs[i], access)) continue;
            if (same(refs[i], ref)) return n;
            n++;
        }
        return -1;
    }

    @Nullable
    public Ref<EntityStore> oldestLive(int group, ComponentAccessor<EntityStore> access)
    {
        for (int i = 0; i < count; i++)
        {
            if (groups[i] == group && live(refs[i], access)) return refs[i];
        }
        return null;
    }

    private static boolean live(Ref<EntityStore> ref, ComponentAccessor<EntityStore> access)
    {
        if (ref == null || !ref.isValid()) return false;
        Owned o = access.getComponent(ref, Ability7.ownedType());
        return o == null || o.live();
    }

    @Nullable
    public Ref<EntityStore> oldest(int group)
    {
        for (int i = 0; i < count; i++)
        {
            if (groups[i] == group && refs[i].isValid()) return refs[i];
        }
        return null;
    }

    @Nullable
    public Ref<EntityStore> newest(int group)
    {
        for (int i = count - 1; i >= 0; i--)
        {
            if (groups[i] == group && refs[i].isValid()) return refs[i];
        }
        return null;
    }

    public static boolean same(@Nullable Ref<EntityStore> a, @Nullable Ref<EntityStore> b) {
        return a == b || (a != null && b != null && a.getIndex() == b.getIndex() && a.getStore() == b.getStore());
    }

    @Override
    public Component<EntityStore> clone() {
        return new OwnedRoster();
    }
}
