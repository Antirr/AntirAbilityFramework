package me.antir.abilityframework.builtin.titles.systems;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.unlock.Unlocking;
import me.antir.abilityframework.builtin.titles.components.RequirementProgressComponent;
import me.antir.abilityframework.builtin.titles.components.TitleComponent;
import me.antir.abilityframework.builtin.titles.data.ITitle;
import me.antir.abilityframework.builtin.titles.data.effect.ITitleEffect;
import me.antir.abilityframework.builtin.titles.data.effect.TitleEffectContext;
import me.antir.abilityframework.builtin.titles.api.events.TitleGrantEvent;
import me.antir.abilityframework.builtin.titles.api.events.TitleGrantEvent.TitleGrantEventType;
import me.antir.abilityframework.builtin.titles.ui.TitleUI;
import me.antir.abilityframework.builtin.titles.unlock.TitleRequirement;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

public class TitleGrantedHandler extends EntityEventSystem<EntityStore, TitleGrantEvent>
{
    public TitleGrantedHandler()
    {
        super(TitleGrantEvent.class);
    }

    @Override
    protected boolean shouldProcessEvent(@Nonnull TitleGrantEvent event)
    {
        return super.shouldProcessEvent(event) && event.type == TitleGrantEventType.GRANT;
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
        PlayerRef playerRef = store.getComponent(ref, PlayerRef.getComponentType());

        if (comp.hasTitle(title.getId()))
        {
            if (playerRef != null)
            {
                TitleUI.showError(playerRef, Message.translation("server.ui.titles.alreadyHave"));
            }
            return;
        }

        comp.addTitle(title.getId());

        RequirementProgressComponent prog = store.getComponent(ref, RequirementProgressComponent.getComponentType());
        if (prog != null) prog.clearForTitle(title.getId());

        TitleEffectContext ctx = new TitleEffectContext(ref, store, commandBuffer, title);
        for (ITitleEffect effect : title.getPassiveEffects()) effect.apply(ctx);

        // Wakes anything gated on holding this title — see TitleRequirement. Raised through the
        // command buffer, so a gate that opens here sees the title the addTitle above just wrote.
        Unlocking.raise(commandBuffer, ref, store.getExternalData().getWorld().getTick(),
            TitleRequirement.signal(title.getId()));

        if (playerRef != null)
        {
            TitleUI.showGranted(playerRef, title);
        }
    }
}
