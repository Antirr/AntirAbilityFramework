package me.antir.abilityframework.builtin.ability3.component.construct.behaviors;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;

import java.util.Arrays;
import java.util.UUID;

/**
 * Owner-side ledger of living constructs (design doc 8): parallel arrays of UUIDs and
 * group names, in spawn order (so index 0 of a group is its oldest member). Persists as
 * strings; refs resolve lazily through entitiesByUuid. Present only on entities that
 * have summoned something.
 */
public class SummonTracker implements Component<EntityStore>
{
    public static final BuilderCodec<SummonTracker> CODEC = BuilderCodec.builder(SummonTracker.class, SummonTracker::new)
        .append(new KeyedCodec<>("Uuids", Codec.STRING_ARRAY), (t, v) -> t.uuids = v, t -> t.uuids)
        .add()
        .append(new KeyedCodec<>("Groups", Codec.STRING_ARRAY), (t, v) -> t.groups = v, t -> t.groups)
        .add()
        .afterDecode(SummonTracker::normalize)
        .build();

    private String[] uuids = new String[0];
    private String[] groups = new String[0];
    // Parsed lazily from uuids (parallel array); persisting stays string-based.
    private transient UUID[] parsed = new UUID[0];

    public static ComponentType<EntityStore, SummonTracker> getComponentType() {
        return AbilitiesModule.summonTrackerType();
    }

    private void normalize()
    {
        if (uuids == null) {
            uuids = new String[0];
        }
        if (groups == null || groups.length != uuids.length) {
            String[] next = new String[uuids.length];
            Arrays.fill(next, "");
            if (groups != null) {
                System.arraycopy(groups, 0, next, 0, Math.min(groups.length, uuids.length));
            }
            groups = next;
        }
        parsed = new UUID[uuids.length];
    }

    public void add(UUID uuid, String group)
    {
        int slot = uuids.length;
        uuids = Arrays.copyOf(uuids, slot + 1);
        groups = Arrays.copyOf(groups, slot + 1);
        parsed = Arrays.copyOf(parsed, slot + 1);
        uuids[slot] = uuid.toString();
        groups[slot] = group;
        parsed[slot] = uuid;
    }

    /** Drops entries whose entity no longer resolves, then returns the group's live count. */
    public int pruneAndCount(Store<EntityStore> store, String group)
    {
        int alive = 0;
        int kept = 0;
        for (int i = 0; i < uuids.length; i++) {
            Ref<EntityStore> ref = resolve(store, i);
            if (ref == null) continue;

            if (kept != i) {
                uuids[kept] = uuids[i];
                groups[kept] = groups[i];
                parsed[kept] = parsed[i];
            }
            kept++;
            if (groups[kept - 1].equalsIgnoreCase(group)) {
                alive++;
            }
        }
        if (kept != uuids.length) {
            uuids = Arrays.copyOf(uuids, kept);
            groups = Arrays.copyOf(groups, kept);
            parsed = Arrays.copyOf(parsed, kept);
        }
        return alive;
    }

    /** The oldest living member of a group (spawn order), or null. */
    public Ref<EntityStore> oldestInGroup(Store<EntityStore> store, String group)
    {
        for (int i = 0; i < uuids.length; i++) {
            if (groups[i].equalsIgnoreCase(group)) {
                Ref<EntityStore> ref = resolve(store, i);
                if (ref != null) return ref;
            }
        }
        return null;
    }

    /** Visits every living tracked construct regardless of group. */
    public void forEach(Store<EntityStore> store, java.util.function.Consumer<Ref<EntityStore>> consumer)
    {
        for (int i = 0; i < uuids.length; i++) {
            Ref<EntityStore> ref = resolve(store, i);
            if (ref != null) {
                consumer.accept(ref);
            }
        }
    }

    /** Visits every living member of a group. */
    public void forEachInGroup(Store<EntityStore> store, String group, java.util.function.Consumer<Ref<EntityStore>> consumer)
    {
        for (int i = 0; i < uuids.length; i++) {
            if (groups[i].equalsIgnoreCase(group)) {
                Ref<EntityStore> ref = resolve(store, i);
                if (ref != null) {
                    consumer.accept(ref);
                }
            }
        }
    }

    public void remove(UUID uuid)
    {
        String key = uuid.toString();
        for (int i = 0; i < uuids.length; i++) {
            if (uuids[i].equalsIgnoreCase(key)) {
                String[] nextUuids = new String[uuids.length - 1];
                String[] nextGroups = new String[groups.length - 1];
                UUID[] nextParsed = new UUID[parsed.length - 1];
                for (int j = 0, k = 0; j < uuids.length; j++) {
                    if (j != i) {
                        nextUuids[k] = uuids[j];
                        nextGroups[k] = groups[j];
                        nextParsed[k] = parsed[j];
                        k++;
                    }
                }
                uuids = nextUuids;
                groups = nextGroups;
                parsed = nextParsed;
                return;
            }
        }
    }

    private Ref<EntityStore> resolve(Store<EntityStore> store, int index)
    {
        UUID uuid = parsed[index];
        if (uuid == null) {
            try {
                uuid = UUID.fromString(uuids[index]);
            } catch (IllegalArgumentException e) {
                return null;
            }
            parsed[index] = uuid;
        }
        Ref<EntityStore> ref = store.getExternalData().getRefFromUUID(uuid);
        return ref != null && ref.isValid() ? ref : null;
    }

    @Override
    public Component<EntityStore> clone()
    {
        SummonTracker copy = new SummonTracker();
        copy.uuids = uuids.clone();
        copy.groups = groups.clone();
        copy.parsed = parsed.clone();
        return copy;
    }
}
