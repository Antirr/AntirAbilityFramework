package me.antir.abilityframework.builtin.ability.data.actions.marker;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerDefs;
import me.antir.abilityframework.builtin.ability.data.marker.Marks;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Takes an authored mark back off.
 *
 * <pre>
 * { "Unmark": "Infinity" }
 * { "Unmark": { "Id": "Exposed", "Target": "Target" } }
 * </pre>
 *
 * Lifting a mark that is not there is not an error.
 */
public final class Unmark implements IAction
{
    private final int markerId;
    private final Subject subject;

    private Unmark(int markerId, Subject subject)
    {
        this.markerId = markerId;
        this.subject = subject;
    }

    /** {@code { "Unmark": "Infinity" }}, or the object form. */
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        String id = Bson.isScalar(body) ? Bson.asString(body) : Bson.str(config, "Id", null);
        if (id == null || id.isEmpty())
        {
            out.error("Id", "an Unmark names the marker it lifts");
            return;
        }

        out.emit(new Unmark(MarkerDefs.id(id), Subject.of(config, "Target", out, Subject.Caster)));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        if (target == null) return;

        Marks.remove(ctx.getStore(), target, ctx.tick(), this.markerId);
    }
}
