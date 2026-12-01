package me.antir.abilityframework.builtin.ability3.core.action.control;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.Anchor;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.entity.InteractionChain;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.entity.InteractionManager;
import com.hypixel.hytale.server.core.modules.interaction.InteractionModule;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.RootInteraction;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * Triggers a {@code RootInteraction} asset on the {@code Target} anchor (default: the
 * caster). This is the seam that lets a data-driven ability reuse the engine's full
 * interaction pipeline — most importantly its Effects block (bone-attached model
 * particles, first-person particles, model trails, synced item animations, camera
 * effects, with their own client-played lifecycle), which the imperative
 * SpawnParticle/PlaySound/CameraShake actions can't reach because those effects ride the
 * interaction packet rather than a server broadcast.
 *
 * <p>You author the RootInteraction + InteractionEffects as a normal interaction asset
 * (validated at load) and reference it here by id; the ability just fires it.
 *
 * <p>The anchor must carry an {@link InteractionManager} component (players do; bare
 * NPCs/projectiles may not) — when absent this no-ops quietly rather than aborting.
 *
 * <p>JSON: {@code {"Type": "RunInteraction", "Interaction": "MyAbility_CastFx"}}
 */
public class RunInteractionAction implements Action
{
    public static final BuilderCodec<RunInteractionAction> CODEC = BuilderCodec.builder(RunInteractionAction.class, RunInteractionAction::new)
        .append(new KeyedCodec<>("Interaction", com.hypixel.hytale.codec.Codec.STRING, true), (a, v) -> a.interactionId = v, a -> a.interactionId).add()
        .append(new KeyedCodec<>("InteractionType", new EnumCodec<>(InteractionType.class)), (a, v) -> a.interactionType = v != null ? v : InteractionType.Use, a -> a.interactionType)
        .documentation("Interaction channel; Use (default) is item-independent.").add()
        .append(new KeyedCodec<>("Target", Anchor.CODEC), (a, v) -> a.target = v != null ? v : Anchor.Caster, a -> a.target).add()
        .build();

    // The authored id (JSON or code); interned to the index in link.
    private String interactionId;
    private int interaction = Integer.MIN_VALUE;
    private InteractionType interactionType = InteractionType.Use;
    private Anchor target = Anchor.Caster;

    @Override
    public void link(LinkContext ctx)
    {
        if (interactionId == null)
        {
            ctx.error("RunInteraction is missing its \"Interaction\"");
            return;
        }
        interaction = ctx.assetIndex(RootInteraction.getAssetMap(), "root interaction", "Interaction", interactionId);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        switch (target)
        {
            case Caster -> run(ctx, ctx.caster);
            case Self -> run(ctx, ctx.self);
            case Targets ->
            {
                for (int i = 0; i < ctx.targetCount; i++)
                    run(ctx, ctx.targets[i]);
            }
        }
    }

    private void run(AbilityContext ctx, Ref<EntityStore> ref)
    {
        if (ref == null || !ref.isValid()) return;

        RootInteraction root = RootInteraction.getAssetMap().getAsset(interaction);
        if (root == null) return;

        // "Does the entity even support interactions" guard: no manager → quiet no-op.
        InteractionManager manager = ctx.store.getComponent(ref, InteractionModule.get().getInteractionManagerComponent());
        if (manager == null) return;

        InteractionContext interactionContext = InteractionContext.forInteraction(manager, ref, interactionType, ctx.store);
        InteractionChain chain = manager.initChain(interactionType, interactionContext, root, false);
        manager.queueExecuteChain(chain);
    }
}
