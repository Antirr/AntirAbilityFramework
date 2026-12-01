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
import java.util.List;

/**
 * Queues mod grants onto the mailbox, normalised to {@code "ModId:stacks"} at role build. An
 * unparseable or non-positive suffix stays part of the id, as in {@link ActionGrantAbilities}.
 *
 * @see BuilderActionGrantMods
 */
public class ActionGrantMods extends ActionBase
{
    /** Normalised {@code "ModId:stacks"} entries. */
    protected final String[] entries;

    public ActionGrantMods(@Nonnull BuilderActionGrantMods builder, @Nonnull BuilderSupport support)
    {
        super(builder);
        this.entries = normalise(builder.getMods(support));
    }

    private static String[] normalise(String[] raw)
    {
        if (raw == null || raw.length == 0) return new String[0];

        List<String> result = new ArrayList<>(raw.length);
        for (String entry : raw)
        {
            if (entry == null || entry.isBlank()) continue;

            String id = entry.trim();
            int stacks = 1;
            int split = id.lastIndexOf(':');
            if (split > 0 && split < id.length() - 1)
            {
                try
                {
                    int parsed = Integer.parseInt(id.substring(split + 1).trim());
                    if (parsed > 0)
                    {
                        stacks = parsed;
                        id = id.substring(0, split).trim();
                    }
                }
                catch (NumberFormatException ignored)
                {
                    // Not a stack suffix: the whole string is the id.
                }
            }
            if (!id.isEmpty()) result.add(id + ':' + stacks);
        }
        return result.toArray(new String[0]);
    }

    @Override
    public boolean execute(@Nonnull Ref<EntityStore> ref, @Nonnull ExecutionSupport executionSupport,
                           @Nullable InfoProvider sensorInfo, double dt, @Nonnull Store<EntityStore> store)
    {
        super.execute(ref, executionSupport, sensorInfo, dt, store);
        if (this.entries.length == 0) return true;

        NpcCastIntent intent = store.ensureAndGetComponent(ref, NpcCastIntent.getComponentType());
        intent.queueGrantMods(this.entries);
        return true;
    }
}
