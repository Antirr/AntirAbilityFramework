package me.antir.abilityframework.builtin.ability3.core.action.spawn;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.ConstructFilter;
import me.antir.abilityframework.builtin.ability3.component.construct.ProjectileReaction;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.program.ProgramBuilder;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;

/**
 * Grants a defender-side projectile interception (design doc 8.10) for as long as the component
 * lives — an active ability's deflect / parry / catch:
 * <pre>{ "Type": "ApplyProjectileReaction", "Outcome": "Redirect", "Filter": { ... } }</pre>
 * Applies to the action's targets (or the caster). Pair with {@code RemoveProjectileReaction} on
 * the ability's end so a Stop-held projectile resumes the instant the ability stops.
 */
public class ApplyProjectileReactionAction implements Action
{
    public static final BuilderCodec<ApplyProjectileReactionAction> CODEC = BuilderCodec.builder(ApplyProjectileReactionAction.class, ApplyProjectileReactionAction::new)
        .append(new KeyedCodec<>("Outcome", ProjectileReaction.Outcome.CODEC), (a, v) -> a.outcome = v, a -> a.outcome)
        .documentation("Ignore (phase through), Stop (freeze until removed), Redirect (reflect, owner can be hit), React (run Actions).").add()
        .append(new KeyedCodec<>("Filter", ConstructFilter.CODEC), (a, v) -> a.filter = v, a -> a.filter)
        .documentation("Which projectiles this affects; omit for all incoming projectiles.").add()
        .append(new KeyedCodec<>("Actions", ActionList.CODEC), (a, v) -> a.reactActions = v, a -> a.reactActions)
        .documentation("React only: actions run on the reacting entity, with the projectile as the target.").add()
        .append(new KeyedCodec<>("ToCaster", Codec.BOOLEAN), (a, v) -> a.toCaster = v != null && v, a -> a.toCaster)
        .documentation("Apply to the caster instead of the targets (default: targets if any, else the caster).").add()
        .build();

    private ProjectileReaction.Outcome outcome = ProjectileReaction.Outcome.Stop;
    private ConstructFilter filter;
    private ActionList reactActions = ActionList.EMPTY;
    private boolean toCaster;

    @Override
    public void link(LinkContext ctx)
    {
        reactActions.link(ctx, "Actions");
    }

    @Override
    public void compileChildren(ProgramBuilder builder)
    {
        reactActions.compile(builder);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (!toCaster && ctx.targetCount > 0)
        {
            for (int i = 0; i < ctx.targetCount; i++) applyTo(ctx, ctx.targets[i]);
        }
        else
        {
            applyTo(ctx, ctx.caster);
        }
    }

    private void applyTo(AbilityContext ctx, Ref<EntityStore> target)
    {
        if (target == null || !target.isValid()) return;
        ProjectileReaction reaction = ctx.ensureComponent(target, ProjectileReaction.getComponentType());
        reaction.outcome = outcome;
        reaction.filter = filter;
        reaction.program = ctx.program;
        reaction.reactActions = reactActions;
    }
}
