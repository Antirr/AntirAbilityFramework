package me.antir.abilityframework.builtin.ability.data.actions.selection;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityCast;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.ActionList;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.QueryKind;
import me.antir.abilityframework.builtin.ability.data.query.QueryResult;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.function.IntConsumer;

/**
 * Runs a body once per thing a {@code Query} found.
 *
 * <pre>
 * { "Query":   { "Frustum": { "Range": "@Reach", "Angle": "@Arc" } } },
 * { "ForEach": { "Take": "Entities", "Do": [ { "DealDamage": { "Amount": 6 } } ] } },
 * { "ForEach": { "Take": "Blocks",   "Do": [ { "BreakBlock": {} } ] } }
 * </pre>
 *
 * <ul>
 * <li>{@code Over}: a query key; default is the last query run.</li>
 * <li>{@code Take}: the kind to iterate; inferred when the sweep holds only one kind (an ambiguous
 *     sweep is a silent no-op).</li>
 * <li>Binding: an entity becomes the {@code Target} (plus its strike point for {@code "At": "Hit"}
 *     when the sweep knew one), a block becomes the block position, a member becomes {@code $Each}.</li>
 * <li>An empty sweep runs nothing and does not set {@code worked}; the cast continues.</li>
 * <li>An iteration that stops is rolled back and the loop continues. Worked if any iteration was.</li>
 * </ul>
 */
public final class ForEach implements IAction
{
    private static final String LAST = "";

    private final String over;
    @Nullable
    private final QueryKind take;
    private final ActionList body;

    public ForEach(String over, @Nullable QueryKind take, ActionList body)
    {
        this.over = over;
        this.take = take;
        this.body = body;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        if (config == null)
        {
            out.error("ForEach", "expects an object with a Do");
            return;
        }

        QueryKind take = null;
        String authored = Bson.str(config, "Take", null);
        if (authored != null && !authored.isEmpty())
        {
            take = QueryKind.of(authored);
            if (take == null)
            {
                out.error("Take", "'" + authored + "' is not a kind of thing; write one of "
                    + QueryKind.spellings());
                return;
            }
        }

        String over = Bson.str(config, "Over", LAST);
        ActionList list = out.block(Bson.get(config, "Do"), "Do");
        if (list.isEmpty())
        {
            out.error("Do", "a loop with no body cannot do anything");
            return;
        }
        out.emit(new ForEach(over == null ? LAST : over, take, list));
    }

    @Override
    public void declare(IntConsumer out) {
        this.body.declare(out);
    }

    // ======================== EXECUTION ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        AbilityCast cast = ctx.cast();
        QueryResult result = this.over.isEmpty() ? cast.lastQuery : cast.query(this.over);
        if (result == null) return;

        QueryKind kind = this.take != null ? this.take : result.soleKind();
        // Empty, or several kinds with no Take (only detectable at runtime).
        if (kind == null) return;

        int count = result.size(kind);
        if (count == 0) return;

        boolean outerWorked = ctx.worked;
        boolean any = false;
        for (int i = 0; i < count; i++)
        {
            ctx.worked = false;
            if (runOne(ctx, result, kind, i)) any = true;
        }
        ctx.worked = outerWorked || any;
    }

    /** True when the iteration did work. */
    private boolean runOne(AbilityContext ctx, QueryResult result, QueryKind kind, int index)
    {
        return switch (kind)
        {
            case ENTITY -> runEntity(ctx, result, index);
            case BLOCK -> runBlock(ctx, result, index);
            case MEMBER -> runMember(ctx, result, index);
        };
    }

    private boolean runEntity(AbilityContext ctx, QueryResult result, int index)
    {
        // Revalidated on read: a result outlives the tick that built it.
        Ref<EntityStore> entity = result.entity(index);
        if (entity == null) return false;

        // Locals rather than an object: this runs per victim per pulse.
        double outerHitX = ctx.hitX();
        double outerHitY = ctx.hitY();
        double outerHitZ = ctx.hitZ();
        boolean outerHadHit = ctx.hasHit();

        Ref<EntityStore> outer = ctx.beginTarget(entity);
        ctx.setHit(result.hitX(index), result.hitY(index), result.hitZ(index), result.hasHit(index));
        try
        {
            return run(ctx);
        }
        finally
        {
            ctx.endTarget(outer);
            ctx.setHit(outerHitX, outerHitY, outerHitZ, outerHadHit);
        }
    }

    private boolean runBlock(AbilityContext ctx, QueryResult result, int index)
    {
        int outerX = ctx.blockX();
        int outerY = ctx.blockY();
        int outerZ = ctx.blockZ();
        boolean outerHad = ctx.hasBlock();

        ctx.setBlock(result.blockX(index), result.blockY(index), result.blockZ(index), true);
        try
        {
            return run(ctx);
        }
        finally
        {
            ctx.setBlock(outerX, outerY, outerZ, outerHad);
        }
    }

    private boolean runMember(AbilityContext ctx, QueryResult result, int index)
    {
        int outer = ctx.beginElement(result.member(index));
        try
        {
            return run(ctx);
        }
        finally
        {
            ctx.endElement(outer);
        }
    }

    /** Runs the body, absorbing a stop (the same rollback a selector does for an option). */
    private boolean run(AbilityContext ctx)
    {
        if (this.body.run(ctx)) return ctx.worked;

        Selector.standDown(ctx);
        return false;
    }
}
