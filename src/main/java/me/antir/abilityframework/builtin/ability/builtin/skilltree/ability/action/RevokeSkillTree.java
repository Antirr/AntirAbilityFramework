package me.antir.abilityframework.builtin.ability.builtin.skilltree.ability.action;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.skillTree.api.SkillTreeService;
import me.antir.abilityframework.builtin.skillTree.components.SkillTreeComponent;
import me.antir.abilityframework.data.asset.Bson;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Takes skill trees away, with everything bought in them. The {@code OnRevoked} counterpart of
 * {@link GrantSkillTree}.
 *
 * <pre>
 * "Leveling": { "OnRevoked": [ { "RevokeSkillTree": "Sword" } ] }
 *
 * { "RevokeSkillTree": { "Tree": "Sword", "Refund": true } }
 * { "RevokeSkillTree": { "Trees": [ "Sword", "Dagger" ], "Target": "Target" } }
 * </pre>
 *
 * <ul>
 * <li>Goes through {@link SkillTreeService#revokeTree}, never the component's method: only the
 *     service removes the effects the nodes granted.</li>
 * <li>{@code "Refund"} (default false) returns spent points, per pool, since a node may draw from a
 *     pool its tree does not.</li>
 * </ul>
 */
public final class RevokeSkillTree implements IAction
{
    private final String[] trees;
    private final boolean refund;
    private final Subject subject;

    public RevokeSkillTree(String[] trees, boolean refund, Subject subject)
    {
        this.trees = trees;
        this.refund = refund;
        this.subject = subject;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);

        List<String> ids = GrantSkillTree.treeIds(body, config);
        if (ids.isEmpty())
        {
            out.error("Tree", "names the skill tree to take away");
            return;
        }

        out.emit(new RevokeSkillTree(ids.toArray(new String[0]),
            Bson.bool(config, "Refund", false),
            Subject.of(config, "Target", out, Subject.Caster)));
    }

    // ======================== RUNNING ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        if (target == null) return;

        CommandBuffer<EntityStore> commandBuffer = ctx.commandBuffer();
        Store<EntityStore> store = commandBuffer != null ? commandBuffer.getStore() : target.getStore();
        if (store == null) return;

        SkillTreeComponent progress = commandBuffer != null
            ? commandBuffer.getComponent(target, SkillTreeComponent.getComponentType())
            : store.getComponent(target, SkillTreeComponent.getComponentType());
        if (progress == null) return;

        for (String treeId : this.trees)
        {
            if (!progress.hasTree(treeId)) continue;

            // Priced before the revoke, which erases the ranks.
            int skill = this.refund ? SkillTreeService.spentIn(progress, treeId, SkillTreeComponent.POOL_SKILL) : 0;
            int innate = this.refund ? SkillTreeService.spentIn(progress, treeId, SkillTreeComponent.POOL_INNATE) : 0;

            SkillTreeService.revokeTree(store, commandBuffer, target, treeId);

            if (skill > 0) SkillTreeService.givePoints(store, commandBuffer, target, SkillTreeComponent.POOL_SKILL, skill);
            if (innate > 0) SkillTreeService.givePoints(store, commandBuffer, target, SkillTreeComponent.POOL_INNATE, innate);
            ctx.worked = true;
        }
    }
}
