package me.antir.abilityframework.builtin.attributes.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.titles.api.TitleAPI;
import me.antir.abilityframework.builtin.attributes.api.events.AttributeChangedEvent;
import me.antir.abilityframework.builtin.titles.components.RequirementProgressComponent;
import me.antir.abilityframework.builtin.titles.components.TitleComponent;
import me.antir.abilityframework.builtin.titles.data.Title;
import me.antir.abilityframework.builtin.titles.data.requirement.AttributeRequirement;
import me.antir.abilityframework.builtin.titles.data.requirement.ITitleRequirement;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Checks {@link AttributeRequirement}s whenever an attribute's effective value changes.
 */
public class TitleAttributeCheck extends EntityEventSystem<EntityStore, AttributeChangedEvent>
{
    public TitleAttributeCheck()
    {
        super(AttributeChangedEvent.class);
    }

    @Nullable
    @Override
    public Query<EntityStore> getQuery() {
        return TitleComponent.getComponentType();
    }

    @Override
    public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                       @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull AttributeChangedEvent event)
    {
        TitleComponent titles = chunk.getComponent(index, TitleComponent.getComponentType());
        if (titles == null) return;

        RequirementProgressComponent prog = chunk.getComponent(index, RequirementProgressComponent.getComponentType());
        if (prog == null) return;

        Ref<EntityStore> ref = chunk.getReferenceTo(index);

        for (Title title : Title.getAssetMap().getAssetMap().values())
        {
            if (titles.hasTitle(title.getId())) continue;

            ITitleRequirement[] requirements = title.getRequirements();
            for (int i = 0; i < requirements.length; i++)
            {
                if (!(requirements[i] instanceof AttributeRequirement attrReq)) continue;
                if (!attrReq.getTypeId().equals(event.typeId)) continue;

                String key = attrReq.progressKey(title.getId(), i);
                if (prog.getProgress(key) >= 1) continue;

                if (event.newValue >= attrReq.getThreshold())
                {
                    prog.setProgress(key, 1);
                    if (areAllRequirementsMet(title, prog))
                    {
                        TitleAPI.grantTitle(ref, commandBuffer, title);
                    }
                }
            }
        }
    }

    private static boolean areAllRequirementsMet(@Nonnull Title title, @Nonnull RequirementProgressComponent prog)
    {
        ITitleRequirement[] requirements = title.getRequirements();
        for (int i = 0; i < requirements.length; i++)
        {
            String key = requirements[i].progressKey(title.getId(), i);
            if (prog.getProgress(key) < requirements[i].getTarget()) return false;
        }
        return true;
    }
}
