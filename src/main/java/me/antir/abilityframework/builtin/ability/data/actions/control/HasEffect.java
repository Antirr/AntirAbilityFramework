package me.antir.abilityframework.builtin.ability.data.actions.control;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.entity.effect.EffectControllerComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.builtin.ability.data.actions.effect.ClearEffects;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Stands the cast down unless the subject is carrying a matching effect.
 *
 * <pre>
 * { "HasEffect": "Burning" }
 * { "HasEffect": { "Debuffs": true, "Except": [ "Reverse_Technique" ] } }
 * { "HasEffect": { "Only": [ "Poison" ], "Not": true } }
 * </pre>
 *
 * Takes the same filter as {@link ClearEffects}, so a has-work test and the cleanse it guards agree
 * on what matches. {@code Not} inverts it.
 */
public final class HasEffect implements IAction
{
    private final ClearEffects.Filter filter;
    private final boolean not;
    private final Subject subject;

    public HasEffect(ClearEffects.Filter filter, boolean not, Subject subject)
    {
        this.filter = filter;
        this.not = not;
        this.subject = subject;
    }

    /** {@code { "HasEffect": "Burning" }}, or the object form with the shared filter. */
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        // A bare id is rewritten into the filter's Only list.
        BsonDocument config = Bson.isScalar(body)
            ? new BsonDocument("Only", body)
            : Bson.asDoc(body);

        out.emit(new HasEffect(ClearEffects.Filter.compile(config, out),
            Bson.bool(config, "Not", false),
            Subject.of(config, "Target", out, Subject.Caster)));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        Ref<EntityStore> target = this.subject.resolve(ctx);
        if (target == null)
        {
            refuse(ctx);
            return;
        }

        EffectControllerComponent controller = ctx.getComponent(target, EffectControllerComponent.getComponentType());
        boolean found = false;
        if (controller != null)
        {
            for (int index : controller.getActiveEffectIndexes())
            {
                if (!this.filter.matches(index)) continue;
                found = true;
                break;
            }
        }
        if (found == this.not) refuse(ctx);
    }

    private void refuse(AbilityContext ctx)
    {
        if (ctx.blocked == null) ctx.blocked = this.not ? "an effect already held" : "no matching effect";
        ctx.stop(AbilityContext.END_REFUSED);
    }
}
