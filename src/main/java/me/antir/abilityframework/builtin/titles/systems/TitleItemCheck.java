package me.antir.abilityframework.builtin.titles.systems;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.titles.api.TitleAPI;
import me.antir.abilityframework.builtin.titles.components.RequirementProgressComponent;
import me.antir.abilityframework.builtin.titles.components.TitleComponent;
import me.antir.abilityframework.builtin.titles.data.Title;
import me.antir.abilityframework.builtin.titles.data.requirement.ITitleRequirement;
import me.antir.abilityframework.builtin.titles.data.requirement.ObtainItemRequirement;

/**
 * Grants titles with {@link ObtainItemRequirement}s when their item-obtain targets are reached.
 * Call {@link #onItemObtained} from your item pickup / inventory-add event handler.
 *
 * <p>TODO: Hook {@link #onItemObtained} into the Hytale item pickup event once the API is known.
 */
public final class TitleItemCheck
{
    private TitleItemCheck() {}

    public static void onItemObtained(Ref<EntityStore> ref, ComponentAccessor<EntityStore> accessor, String itemId)
    {
        RequirementProgressComponent prog = accessor.getComponent(ref, RequirementProgressComponent.getComponentType());
        if (prog == null) return;

        TitleComponent titles = accessor.getComponent(ref, TitleComponent.getComponentType());
        if (titles == null) return;

        for (Title title : Title.getAssetMap().getAssetMap().values())
        {
            if (titles.hasTitle(title.getId())) continue;

            ITitleRequirement[] requirements = title.getRequirements();
            for (int i = 0; i < requirements.length; i++)
            {
                if (!(requirements[i] instanceof ObtainItemRequirement itemReq)) continue;
                if (!itemReq.getItemId().equals(itemId)) continue;

                String key = itemReq.progressKey(title.getId(), i);
                int newCount = prog.incrementProgress(key, 1);

                if (newCount >= itemReq.getTarget() && areAllRequirementsMet(title, prog))
                {
                    TitleAPI.grantTitle(ref, accessor, title);
                }
            }
        }
    }

    private static boolean areAllRequirementsMet(Title title, RequirementProgressComponent prog)
    {
        ITitleRequirement[] requirements = title.getRequirements();
        for (int i = 0; i < requirements.length; i++)
        {
            if (prog.getProgress(requirements[i].progressKey(title.getId(), i)) < requirements[i].getTarget())
                return false;
        }
        return true;
    }
}
