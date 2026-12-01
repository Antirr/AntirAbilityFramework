package me.antir.abilityframework.builtin.ability.builtin.skilltree.ability.action;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.builtin.skillTree.api.SkillTreeService;
import me.antir.abilityframework.builtin.skillTree.components.SkillTreeComponent;
import me.antir.abilityframework.data.asset.Bson;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Gives skill points.
 *
 * <pre>
 * { "GiveSkillTreePoints": 1 }
 * { "GiveSkillTreePoints": { "Amount": 2, "Pool": "Innate" } }
 * { "GiveSkillTreePoints": { "Amount": "Level", "Tree": "Innate_Limitless" } }
 * </pre>
 *
 * <ul>
 * <li>{@code "Amount"}: a {@link Value}, rounded; zero or negative gives nothing.</li>
 * <li>{@code "Pool"}: {@code "Skill"} (default) or {@code "Innate"}. Wins over {@code "Tree"}.</li>
 * <li>{@code "Tree"}: derive the pool from a tree via {@link SkillTreeComponent#poolFor}.</li>
 * <li>{@code "Target"}: subject, default caster.</li>
 * </ul>
 */
public final class GiveSkillTreePoints implements IAction
{
    private final Value amount;
    private final String pool;
    private final String tree;
    private final Subject subject;

    public GiveSkillTreePoints(Value amount, String pool, String tree, Subject subject)
    {
        this.amount = amount;
        this.pool = pool;
        this.tree = tree;
        this.subject = subject;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        BsonValue authored = Bson.isScalar(body) ? body : Bson.get(config, "Amount");
        if (authored == null)
        {
            out.error("Amount", "a point grant states how many");
            return;
        }

        out.emit(new GiveSkillTreePoints(
            out.value(authored, "GiveSkillTreePoints.Amount", 1.0f),
            Bson.str(config, "Pool", ""),
            Bson.str(config, "Tree", ""),
            Subject.of(config, "Target", out, Subject.Caster)));
    }

    // ======================== RUNNING ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        if (target == null) return;

        int points = Math.round(this.amount.get(ctx));
        if (points <= 0) return;

        CommandBuffer<EntityStore> commandBuffer = ctx.commandBuffer();
        Store<EntityStore> store = commandBuffer != null ? commandBuffer.getStore() : target.getStore();
        if (store == null) return;

        String into = !this.pool.isEmpty() ? this.pool : SkillTreeComponent.poolFor(this.tree);
        if (SkillTreeService.givePoints(store, commandBuffer, target, into, points)) ctx.worked = true;
    }
}
