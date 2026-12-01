package me.antir.abilityframework.builtin.ability3.core.unlock;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * The eval context handed to {@link UnlockRequirement#isMet} — purpose-built for the unlock
 * layer (compare {@link AbilityContext} which is the in-flight
 * cast context). Holds only what an unlock check needs: the owning entity, the ability id
 * being gated, its intended level, and accessors to read live components. One instance is
 * reused across a whole reevaluate sweep ({@link #begin}); component reads go through the
 * command buffer when present (buffered view, matching the cast path) and fall back to the
 * store.
 */
public final class UnlockContext
{
    public Store<EntityStore> store;
    public CommandBuffer<EntityStore> commandBuffer;
    public Ref<EntityStore> entity;
    public String abilityId;
    /** The intended/learn level of the gated ability (rarely needed; AbilityLevel reads OTHER abilities). */
    public int level = 1;

    private ComponentAccessor<EntityStore> reader;

    /**
     * Accessor form for callers that hold one handle rather than the pair — a {@link CommandBuffer}
     * is split back into its store so requirements that need both ({@code SkillNodeRequirement})
     * still see them.
     */
    public void begin(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> entity, String abilityId, int level)
    {
        if (accessor instanceof CommandBuffer<EntityStore> buffer) begin(buffer.getStore(), buffer, entity, abilityId, level);
        else begin((Store<EntityStore>) accessor, null, entity, abilityId, level);
    }

    public void begin(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity,
                      String abilityId, int level)
    {
        this.store = store;
        this.commandBuffer = commandBuffer;
        this.entity = entity;
        this.abilityId = abilityId;
        this.level = level;
        this.reader = commandBuffer != null ? commandBuffer : store;
    }

    /** The read accessor (command buffer when present, else the store) — pass to AbilityData.read etc. */
    public ComponentAccessor<EntityStore> reader() {
        return reader;
    }
}
