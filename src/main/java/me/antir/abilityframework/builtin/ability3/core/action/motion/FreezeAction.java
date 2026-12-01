package me.antir.abilityframework.builtin.ability3.core.action.motion;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.Anchor;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.entity.Frozen;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.Marker.PullHold;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * Adds or removes the engine {@link Frozen} marker on the anchor entity — the same primitive
 * the builder entity tool uses to pick up a mob. A {@code Frozen} NPC's whole role tick is
 * skipped ({@code RoleSystems}: no steering, no gravity, no {@code MotionController} writing
 * {@code TransformComponent}), so it becomes completely inert and an external
 * {@code setPosition} holds it perfectly still — that is how {@link HoldInFrontAction} carries
 * a grabbed entity without the physics fighting it. Unfreeze (throw/release) to hand the entity
 * back to its own physics so an applied throw velocity actually launches it.
 *
 * <p>Inert on players (they aren't driven by {@code RoleSystems}), so a mixed target buffer is
 * safe.
 *
 * <pre>{ "Type": "Freeze", "Frozen": true,  "Target": "Targets" }   // grab: halt the mob
 * { "Type": "Freeze", "Frozen": false, "Target": "Self" }      // release: hand it back</pre>
 */
public class FreezeAction implements Action
{
    public static final BuilderCodec<FreezeAction> CODEC = BuilderCodec.builder(FreezeAction.class, FreezeAction::new)
        .<Boolean>append(new KeyedCodec<>("Frozen", Codec.BOOLEAN), (a, v) -> a.frozen = v == null || v, a -> a.frozen)
        .documentation("true = freeze (halt the entity in place), false = unfreeze (resume its physics). Default true.").add()
        .append(new KeyedCodec<>("Target", Anchor.CODEC), (a, v) -> a.target = v != null ? v : Anchor.Targets, a -> a.target)
        .documentation("Who to (un)freeze: Targets (default, the gathered buffer), Caster, or Self.").add()
        .build();

    private boolean frozen = true;
    private Anchor target = Anchor.Targets;

    public FreezeAction() {}

    public FreezeAction(boolean frozen) { this.frozen = frozen; }

    public FreezeAction target(Anchor target) { this.target = target != null ? target : Anchor.Targets; return this; }

    @Override
    public void link(LinkContext ctx) {}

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
        if (frozen)
        {
            ctx.commandBuffer.ensureComponent(entity, Frozen.getComponentType());
        }
        else
        {
            // Unfreeze is a release: clear any pin session too, or PinFollowSystem keeps writing
            // the transform against the resumed physics.
            ctx.commandBuffer.tryRemoveComponent(entity, Frozen.getComponentType());
            ctx.commandBuffer.tryRemoveComponent(entity, PullHold.getComponentType());
        }
    }
}
