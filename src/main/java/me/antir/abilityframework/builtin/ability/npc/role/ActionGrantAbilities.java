package me.antir.abilityframework.builtin.ability.npc.role;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.asset.builder.BuilderSupport;
import com.hypixel.hytale.server.npc.corecomponents.ActionBase;
import com.hypixel.hytale.server.npc.instructions.ExecutionSupport;
import com.hypixel.hytale.server.npc.sensorinfo.InfoProvider;
import me.antir.abilityframework.builtin.ability.npc.NpcCastIntent;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Queues a kit onto the mailbox, one batch per distinct level. @see BuilderActionGrantAbilities */
public class ActionGrantAbilities extends ActionBase
{
    /** Ability ids grouped by level. */
    protected final Map<Integer, String[]> byLevel;

    public ActionGrantAbilities(@Nonnull BuilderActionGrantAbilities builder, @Nonnull BuilderSupport support)
    {
        super(builder);
        this.byLevel = parse(builder.getAbilities(support), builder.getLevel(support));
    }

    /**
     * Splits {@code "AbilityId:level"} entries into level buckets; a bare id takes {@code defaultLevel}.
     * An unparseable or non-positive suffix stays part of the id rather than dropping the entry.
     */
    private static Map<Integer, String[]> parse(String[] entries, int defaultLevel)
    {
        Map<Integer, String[]> result = new LinkedHashMap<>();
        if (entries == null || entries.length == 0) return result;

        int fallback = Math.max(1, defaultLevel);
        Map<Integer, List<String>> buckets = new LinkedHashMap<>();
        for (String entry : entries)
        {
            if (entry == null || entry.isBlank()) continue;

            String id = entry.trim();
            int level = fallback;
            int split = id.lastIndexOf(':');
            if (split > 0 && split < id.length() - 1)
            {
                try
                {
                    int parsed = Integer.parseInt(id.substring(split + 1).trim());
                    if (parsed > 0)
                    {
                        level = parsed;
                        id = id.substring(0, split).trim();
                    }
                }
                catch (NumberFormatException ignored)
                {
                    // Not a level suffix: the whole string is the id.
                }
            }
            if (!id.isEmpty()) buckets.computeIfAbsent(level, key -> new ArrayList<>()).add(id);
        }

        for (Map.Entry<Integer, List<String>> bucket : buckets.entrySet())
            result.put(bucket.getKey(), bucket.getValue().toArray(new String[0]));
        return result;
    }

    @Override
    public boolean execute(@Nonnull Ref<EntityStore> ref, @Nonnull ExecutionSupport executionSupport,
                           @Nullable InfoProvider sensorInfo, double dt, @Nonnull Store<EntityStore> store)
    {
        super.execute(ref, executionSupport, sensorInfo, dt, store);
        if (this.byLevel.isEmpty()) return true;

        NpcCastIntent intent = store.ensureAndGetComponent(ref, NpcCastIntent.getComponentType());
        for (Map.Entry<Integer, String[]> batch : this.byLevel.entrySet())
            intent.queueGrants(batch.getValue(), batch.getKey());
        return true;
    }
}
