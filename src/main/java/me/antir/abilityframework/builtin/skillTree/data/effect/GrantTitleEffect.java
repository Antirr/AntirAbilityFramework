package me.antir.abilityframework.builtin.skillTree.data.effect;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.skillTree.data.nodes.ISkillNode;
import me.antir.abilityframework.builtin.titles.api.TitleAPI;
import me.antir.abilityframework.builtin.titles.data.ITitle;
import me.antir.abilityframework.builtin.titles.api.events.TitleEquipEvent;
import me.antir.abilityframework.builtin.titles.api.events.TitleEquipEvent.TitleEquipEventType;
import me.antir.abilityframework.builtin.titles.api.events.TitleGrantEvent;
import me.antir.abilityframework.builtin.titles.api.events.TitleGrantEvent.TitleGrantEventType;

import javax.annotation.Nullable;

/**
 * Awards a title on purchase — the capstone of a branch reading as a name the player wears rather
 * than another number.
 *
 * <p>Dispatched as the same {@link TitleGrantEvent} the command and interaction paths use, so the
 * grant is vetoable and the title's own effects fire through {@code TitleGrantedHandler}. Events go
 * through the command buffer: this runs inside the unlock event's dispatch, where
 * {@link TitleAPI#grantTitle} (a store invoke) would hit "Store is currently processing!".
 *
 * <p>An unknown title id is a no-op rather than an error — the titles module may not be deployed.
 *
 * <pre>{@code
 * { "Type": "GrantTitle", "TitleId": "Honored_One" }
 * { "Type": "GrantTitle", "TitleId": "The_Strongest", "Equip": true }
 * }</pre>
 */
public class GrantTitleEffect implements ISkillNodeEffect
{
    public static final BuilderCodec<GrantTitleEffect> CODEC;

    private String titleId = "";
    private boolean equip;

    public GrantTitleEffect() {}

    public String getTitleId() {
        return titleId;
    }

    public boolean isEquip() {
        return equip;
    }

    @Override
    public void apply(Ref<EntityStore> ref, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, ISkillNode node)
    {
        ITitle title = resolve();
        if (title == null) return;

        dispatch(ref, store, commandBuffer, new TitleGrantEvent(title, TitleGrantEventType.GRANT));
        if (equip) dispatch(ref, store, commandBuffer, new TitleEquipEvent(title, TitleEquipEventType.EQUIP));
    }

    @Override
    public void remove(Ref<EntityStore> ref, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, ISkillNode node)
    {
        ITitle title = resolve();
        if (title != null) dispatch(ref, store, commandBuffer, new TitleGrantEvent(title, TitleGrantEventType.REMOVE));
    }

    @Nullable
    @Override
    public String describe()
    {
        if (titleId.isEmpty()) return null;

        ITitle title = resolve();
        String name = title != null && title.getDisplayName() != null ? title.getDisplayName() : titleId;
        return "Awards the title \"" + name + "\"";
    }

    @Nullable
    private ITitle resolve() {
        return titleId.isEmpty() ? null : TitleAPI.getTitle(titleId);
    }

    private static void dispatch(Ref<EntityStore> ref, Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer,
                                 com.hypixel.hytale.component.system.EcsEvent event)
    {
        if (commandBuffer != null) commandBuffer.invoke(ref, event);
        else store.invoke(ref, event);
    }

    static
    {
        CODEC = BuilderCodec.builder(GrantTitleEffect.class, GrantTitleEffect::new)
                .append(new KeyedCodec<>("TitleId", Codec.STRING), (e, v) -> e.titleId = v != null ? v : "", e -> e.titleId)
                .documentation("Title asset id, e.g. Honored_One.").add()
                .append(new KeyedCodec<>("Equip", Codec.BOOLEAN), (e, v) -> e.equip = v != null && v, e -> e.equip)
                .documentation("Also equip the title, not just add it to the collection.").add()
                .build();
    }
}
