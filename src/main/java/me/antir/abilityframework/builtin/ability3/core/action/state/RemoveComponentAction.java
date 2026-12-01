package me.antir.abilityframework.builtin.ability3.core.action.state;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.Anchor;
import me.antir.abilityframework.builtin.ability3.core.action.ComponentTypes;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Strips one or more registered components from the anchor entity — the generic counterpart to
 * {@link AddComponentAction}.
 *
 * <p>Removal needs nothing but the {@link ComponentType}: no codec, no field data, no cast
 * context. So every component is addressable here, including the framework's non-persistent
 * ones reached through a {@link ComponentTypes} alias.
 *
 * <p>Listing several components is not sugar for several actions — coupled state has to come off
 * together. Releasing a held entity must clear the pin session in the same breath as the freeze,
 * or the pin system keeps writing its transform against the resumed physics:
 *
 * <pre>{ "Type": "RemoveComponent", "Components": ["Frozen", "PullHold"], "Target": "Targets" }</pre>
 *
 * <p>Removing a component that isn't attached is a no-op.
 */
public class RemoveComponentAction implements Action
{
    private static final String[] NO_NAMES = new String[0];

    public static final BuilderCodec<RemoveComponentAction> CODEC = BuilderCodec.builder(RemoveComponentAction.class, RemoveComponentAction::new)
        .append(new KeyedCodec<>("Components", Codec.STRING_ARRAY, true), (a, v) -> a.componentNames = v != null ? v : NO_NAMES, a -> a.componentNames)
        .documentation("Registered component names to strip, e.g. [\"Frozen\", \"PullHold\"].").add()
        .append(new KeyedCodec<>("Target", Anchor.CODEC), (a, v) -> a.target = v != null ? v : Anchor.Targets, a -> a.target)
        .documentation("Who to strip from: Targets (default, the gathered buffer), Caster, or Self.").add()
        .build();

    private String[] componentNames = NO_NAMES;
    private Anchor target = Anchor.Targets;

    @SuppressWarnings("unchecked")
    private transient ComponentType<EntityStore, Component<EntityStore>>[] types = new ComponentType[0];

    @Override
    @SuppressWarnings("unchecked")
    public void link(LinkContext ctx)
    {
        if (componentNames.length == 0)
        {
            ctx.push("Components");
            ctx.error("at least one component name is required");
            ctx.pop();
            return;
        }

        types = new ComponentType[componentNames.length];
        for (int i = 0; i < componentNames.length; i++)
        {
            types[i] = ComponentTypes.resolve(ctx, "Components", componentNames[i]);
        }
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        switch (target)
        {
            case Caster -> apply(ctx, ctx.caster);
            case Self -> apply(ctx, ctx.self);
            case Targets ->
            {
                for (int i = 0; i < ctx.targetCount; i++) apply(ctx, ctx.targets[i]);
            }
        }
    }

    private void apply(AbilityContext ctx, Ref<EntityStore> entity)
    {
        if (entity == null || !entity.isValid()) return;

        for (ComponentType<EntityStore, Component<EntityStore>> type : types)
        {
            if (type != null) ctx.commandBuffer.tryRemoveComponent(entity, type);
        }
    }
}
