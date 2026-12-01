package me.antir.abilityframework.builtin.ability.data.actions.selection;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityRefs;
import me.antir.abilityframework.components.PendingAttach;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.ActionList;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.QueryKind;
import me.antir.abilityframework.builtin.ability.data.query.QueryResult;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Keeps hold of an entity under a name, so a later cast can act on it.
 *
 * <pre>
 * { "Hold": "Controlled" }                            the first thing the last query found
 * { "Hold": { "Key": "Controlled", "From": "Target" } }
 * { "Drop": "Controlled" }
 * </pre>
 *
 * <ul>
 * <li>Held refs are validated on read, so a dead construct simply stops being held and losing it is
 *     an ordinary guard ({@code "When": "Held.Controlled"}).</li>
 * <li>Holding nothing refuses the move (running {@code Fail} first). Dropping nothing is fine.</li>
 * </ul>
 */
public final class Hold implements IAction
{
    private final int key;

    /** Null means the last query's first hit. */
    @Nullable
    private final Subject from;

    private final boolean drop;

    private final ActionList onFail;

    public Hold(int key, @Nullable Subject from, boolean drop, ActionList onFail)
    {
        this.key = key;
        this.from = from;
        this.drop = drop;
        this.onFail = onFail;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out) {
        compile(body, entry, out, false);
    }

    public static void compileDrop(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out) {
        compile(body, entry, out, true);
    }

    private static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out, boolean drop)
    {
        BsonDocument config = Bson.asDoc(body);
        String key = Bson.isScalar(body) ? Bson.asString(body) : Bson.str(config, "Key", null);
        if (key == null || key.isEmpty())
        {
            out.error("Key", "names nothing to hold under");
            return;
        }

        Subject from = config != null && Bson.has(config, "From")
            ? Subject.of(config, "From", out, Subject.Target) : null;

        out.emit(new Hold(AbilityRefs.KEYS.intern(key), from, drop,
            out.block(Bson.get(entry, "Fail"), "Fail", AbilityCompile.Reach.CONDITIONAL)));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (this.drop)
        {
            AbilityRefs refs = ctx.getComponent(ctx.getCasterRef(), AbilityRefs.getComponentType());
            if (refs != null && refs.remove(this.key)) ctx.worked = true;
            return;
        }

        Ref<EntityStore> entity = this.from != null ? this.from.resolve(ctx) : firstFound(ctx);
        if (entity == null)
        {
            this.onFail.run(ctx);
            ctx.flow = AbilityContext.RUN;
            ctx.stop(AbilityContext.END_REFUSED);
            return;
        }

        AbilityRefs refs = PendingAttach.attach(ctx.getStore(), ctx.getCasterRef(),
            AbilityRefs.getComponentType(), AbilityRefs::new, ctx.tick());
        refs.hold(this.key, entity, ctx.tick());
        ctx.worked = true;
    }

    /** The first entity the last sweep found, or the seeded target when nothing swept. */
    @Nullable
    private static Ref<EntityStore> firstFound(AbilityContext ctx)
    {
        QueryResult result = ctx.cast().lastQuery;
        if (result != null && result.size(QueryKind.ENTITY) > 0) return result.entity(0);
        return Subject.Target.resolve(ctx);
    }
}
