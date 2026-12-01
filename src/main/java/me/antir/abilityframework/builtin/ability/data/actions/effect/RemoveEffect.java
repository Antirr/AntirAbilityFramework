package me.antir.abilityframework.builtin.ability.data.actions.effect;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.effectExtension.api.EntityEffects;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Takes one named effect back off.
 *
 * <pre>
 * { "RemoveEffect": "Reverse_Technique" }
 * { "RemoveEffect": { "Effect": "Rooted", "Target": "Target" } }
 * </pre>
 *
 * <p>Teardown for {@link ApplyEffect}. Removing an absent effect is a no-op.
 */
public final class RemoveEffect implements IAction
{
    private final int effectIndex;
    private final Subject subject;

    public RemoveEffect(int effectIndex, Subject subject)
    {
        this.effectIndex = effectIndex;
        this.subject = subject;
    }

    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String id = Bson.isScalar(body) ? Bson.asString(body) : Bson.str(config, "Effect", "");
        if (id == null || id.isEmpty())
        {
            out.error("Effect", "a removed effect names the effect asset");
            return;
        }

        int index = ApplyEffect.indexOf(id);
        if (index == Integer.MIN_VALUE)
        {
            out.error("Effect", "'" + id + "' is not an entity effect");
            return;
        }
        out.emit(new RemoveEffect(index, Subject.of(config, "Target", out, Subject.Caster)));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        CommandBuffer<EntityStore> commandBuffer = ctx.commandBuffer();
        if (target == null || commandBuffer == null) return;

        // Queued: this can run inside a damage dispatch iterating the effect map.
        EntityEffects.remove(target, commandBuffer, this.effectIndex);
    }
}
