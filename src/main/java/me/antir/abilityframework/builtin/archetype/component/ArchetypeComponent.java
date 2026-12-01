package me.antir.abilityframework.builtin.archetype.component;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntSet;
import me.antir.abilityframework.builtin.archetype.api.ArchetypeService;
import me.antir.abilityframework.builtin.archetype.ArchetypesModule;
import me.antir.abilityframework.builtin.archetype.data.IArchetype;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * ECS component tracking active archetypes and their accumulated XP.
 *
 * <p>Archetypes are keyed by their integer index in
 * {@link com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap} — resolve a name to its
 * index once at startup via {@link ArchetypeService#getIndex(String)} and store it in a static
 * field (see {@code DefaultEntityStatTypes} pattern). All component methods take {@code int index}
 * for O(1) hash access with no string lookups.
 *
 * <p>Serialized as an array of {@code { "Name": "warrior", "Xp": 250 }} entries; names are
 * resolved back to indices on load via {@link ArchetypeService#getIndex(String)}.
 *
 * <p>Level is not stored — computed on demand from XP via {@link IArchetype#computeLevel}.
 */
public class ArchetypeComponent implements Component<EntityStore>
{
    public static final BuilderCodec<ArchetypeComponent> CODEC;

    /** index → total accumulated XP. Keyset is the set of active archetypes. */
    private Int2IntMap xp = new Int2IntOpenHashMap();

    public static ComponentType<EntityStore, ArchetypeComponent> getComponentType() {
        return ArchetypesModule.get().getArchetypeComponentType();
    }

    public ArchetypeComponent() {}

    public boolean has(int index) {
        return xp.containsKey(index);
    }

    public boolean has(@Nonnull IArchetype archetype) {
        return has(ArchetypeService.getIndex(archetype.getId()));
    }

    public void add(int index) {
        xp.putIfAbsent(index, 0);
    }

    public void remove(int index) {
        xp.remove(index);
    }

    public int getXp(int index) {
        return xp.getOrDefault(index, 0);
    }

    public void addXp(int index, int amount)
    {
        if (xp.containsKey(index))
            xp.put(index, xp.get(index) + amount);
    }

    /** Computes the current mastery level from stored XP. Returns {@code 0} if not masterable. */
    public int getLevel(int index)
    {
        IArchetype archetype = ArchetypeService.get(index);
        return archetype != null ? archetype.computeLevel(getXp(index)) : 0;
    }

    /** Returns the set of active archetype indices. */
    @Nonnull
    public IntSet getActiveIndices() {
        return xp.keySet();
    }

    /** Resolves and returns all active archetypes from the asset map. Unregistered indices are skipped. */
    @Nonnull
    public List<IArchetype> getActive()
    {
        return xp.keySet().intStream()
                .mapToObj(ArchetypeService::get)
                .filter(Objects::nonNull)
                .collect(Collectors.toList());
    }

    @Nullable
    @Override
    public Component<EntityStore> clone()
    {
        ArchetypeComponent copy = new ArchetypeComponent();
        copy.xp = new Int2IntOpenHashMap(this.xp);
        return copy;
    }

    private static class XpEntry
    {
        private static final BuilderCodec<XpEntry> CODEC;
        private String name;
        private int xp;

        XpEntry() {}

        static
        {
            CODEC = BuilderCodec.builder(XpEntry.class, XpEntry::new)
                    .append(new KeyedCodec<>("Name", Codec.STRING), (entry, value) -> entry.name = value, entry -> entry.name).add()
                    .append(new KeyedCodec<>("Xp",   Codec.INTEGER), (entry, value) -> entry.xp = value != null ? value : 0, entry -> entry.xp).add()
                    .build();
        }
    }

    static
    {
        CODEC = BuilderCodec.builder(ArchetypeComponent.class, ArchetypeComponent::new)
                .append(new KeyedCodec<>("Data", new ArrayCodec<>(XpEntry.CODEC, XpEntry[]::new)),
                        (archetypes, value) ->
                        {
                            archetypes.xp = new Int2IntOpenHashMap();
                            if (value != null) for (XpEntry entry : value)
                            {
                                if (entry.name == null) continue;
                                int index = ArchetypeService.getIndex(entry.name);
                                if (index >= 0) archetypes.xp.put(index, entry.xp);
                            }
                        },
                        archetypes ->
                        {
                            List<XpEntry> list = new ArrayList<>();
                            for (Int2IntMap.Entry entry : archetypes.xp.int2IntEntrySet())
                            {
                                IArchetype archetype = ArchetypeService.get(entry.getIntKey());
                                if (archetype == null) continue;
                                XpEntry expEntry = new XpEntry();
                                expEntry.name = archetype.getId();
                                expEntry.xp = entry.getIntValue();
                                list.add(expEntry);
                            }
                            return list.toArray(new XpEntry[0]);
                        }).add()
                .build();
    }
}
