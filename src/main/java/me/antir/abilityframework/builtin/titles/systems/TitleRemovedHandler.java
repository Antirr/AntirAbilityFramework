package me.antir.abilityframework.builtin.titles.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import me.antir.abilityframework.builtin.titles.ui.TitleUI;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.titles.components.RequirementProgressComponent;
import me.antir.abilityframework.builtin.titles.components.TitleComponent;
import me.antir.abilityframework.builtin.titles.data.ITitle;
import me.antir.abilityframework.builtin.titles.data.effect.ITitleEffect;
import me.antir.abilityframework.builtin.titles.data.effect.TitleEffectContext;
import me.antir.abilityframework.builtin.titles.api.events.TitleEquipEvent;
import me.antir.abilityframework.builtin.titles.api.events.TitleEquipEvent.TitleEquipEventType;
import me.antir.abilityframework.builtin.titles.api.events.TitleGrantEvent;
import me.antir.abilityframework.builtin.titles.api.events.TitleGrantEvent.TitleGrantEventType;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

public class TitleRemovedHandler extends EntityEventSystem<EntityStore, TitleGrantEvent>
{
    public TitleRemovedHandler()
    {
        super(TitleGrantEvent.class);
    }

    @Override
    protected boolean shouldProcessEvent(@Nonnull TitleGrantEvent event)
    {
        return super.shouldProcessEvent(event) && event.type == TitleGrantEventType.REMOVE;
    }

    @Nullable
    @Override
    public Query<EntityStore> getQuery()
    {
        return TitleComponent.getComponentType();
    }

    @Override
    public void handle(int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                       @Nonnull CommandBuffer<EntityStore> commandBuffer, @Nonnull TitleGrantEvent event)
    {
        Ref<EntityStore> ref = chunk.getReferenceTo(index);
        TitleComponent comp = chunk.getComponent(index, TitleComponent.getComponentType());
        if (comp == null) return;

        ITitle title = event.title;
        if (!comp.hasTitle(title.getId())) return;

        // Auto-unequip first so equip effects and synergies are cleaned up
        if (comp.getEquippedTitleIds().contains(title.getId()))
        {
            // Through the buffer — a nested Store.invoke from inside an event handler crashes
            // the moment an unequip effect queues a component write.
            commandBuffer.invoke(ref, new TitleEquipEvent(title, TitleEquipEventType.UNEQUIP));
        }

        comp.removeTitle(title.getId());

        RequirementProgressComponent prog = store.getComponent(ref, RequirementProgressComponent.getComponentType());
        if (prog != null) prog.clearForTitle(title.getId());

        TitleEffectContext ctx = new TitleEffectContext(ref, store, commandBuffer, title);
        for (ITitleEffect effect : title.getPassiveEffects()) effect.remove(ctx);

        PlayerRef playerRef = store.getComponent(ref, PlayerRef.getComponentType());
        if (playerRef != null)
        {
            TitleUI.showRemoved(playerRef, title);
        }
    }
}
