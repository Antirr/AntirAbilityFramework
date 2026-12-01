package me.antir.abilityframework.builtin.ability.builtin.skilltree.ability.action;

import me.antir.abilityframework.builtin.ability.api.AbilityApi;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.AbilityStorageComponent;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.ActionList;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.leveling.Leveling;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.skillTree.api.SkillTreeService;
import me.antir.abilityframework.builtin.skillTree.data.SkillTreeData;
import me.antir.abilityframework.data.asset.Bson;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Grants skill trees (and optionally points) to the caster or a subject.
 *
 * <pre>
 * "Leveling": { "OnLearned": [ { "GrantSkillTree": "Sword" } ] }
 *
 * { "GrantSkillTree": { "Trees": [ "Sword", "Dagger" ], "Points": 1, "Pool": "" } }
 * { "GrantSkillTree": { "Tree": "Innate_Limitless", "Target": "Target" } }
 * </pre>
 *
 * <ul>
 * <li>The ability owns the tree: the tree carries no gate of its own, being granted is the gate.</li>
 * <li>{@code OnLearned} fires once, when the ability enters the library, so {@link #reconcile}
 *     re-derives {@code OnLearned} grants on join. Grants written elsewhere are not repaired.</li>
 * </ul>
 */
public final class GrantSkillTree implements IAction
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    private static final Set<String> WARNED = ConcurrentHashMap.newKeySet();

    /** At least one, checked at compile. */
    private final String[] trees;

    private final int points;
    private final String pool;

    private final Subject subject;

    public GrantSkillTree(String[] trees, int points, String pool, Subject subject)
    {
        this.trees = trees;
        this.points = points;
        this.pool = pool;
        this.subject = subject;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);

        List<String> ids = treeIds(body, config);
        if (ids.isEmpty())
        {
            out.error("Tree", "names the skill tree to grant — the FILENAME, which is case-sensitive");
            return;
        }

        out.emit(new GrantSkillTree(ids.toArray(new String[0]),
            Math.max(0, Bson.i(config, "Points", 0)),
            Bson.str(config, "Pool", ""),
            Subject.of(config, "Target", out, Subject.Caster)));
    }

    /** A bare string, or {@code Tree} plus {@code Trees}; blanks dropped. Shared with {@link RevokeSkillTree}. */
    static List<String> treeIds(@Nullable BsonValue body, @Nullable BsonDocument config)
    {
        List<String> ids = new ArrayList<>();
        if (Bson.isScalar(body))
        {
            String single = Bson.asString(body);
            if (single != null && !single.isEmpty()) ids.add(single);
            return ids;
        }

        String single = Bson.str(config, "Tree", "");
        if (single != null && !single.isEmpty()) ids.add(single);
        for (String id : Bson.strings(config, "Trees")) if (id != null && !id.isEmpty()) ids.add(id);
        return ids;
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

        boolean changed = false;
        for (String treeId : this.trees)
        {
            warnUnknown(treeId);
            changed |= SkillTreeService.grantTree(store, commandBuffer, target, treeId);
        }

        if (this.points > 0)
        {
            SkillTreeService.givePoints(store, commandBuffer, target, this.pool, this.points);
            changed = true;
        }

        // Only a real change counts as work, so a selector option that only grants stops offering itself.
        if (changed) ctx.worked = true;
    }

    // ======================== REPAIR ========================
    /**
     * Re-grants every tree the entity's known abilities declare in {@code OnLearned}; returns how many
     * were new. Idempotent. Reads the entity's own leveling (with mods), not the file's.
     */
    public static int reconcile(Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer,
                                Ref<EntityStore> entity)
    {
        ComponentAccessor<EntityStore> access = commandBuffer != null ? commandBuffer : store;

        if (entity == null || !entity.isValid()) return 0;
        AbilityStorageComponent storage = access.getComponent(entity, AbilityStorageComponent.getComponentType());
        if (storage == null || storage.isEmpty()) return 0;

        int[] granted = {0};
        storage.forEach(row ->
        {
            Leveling leveling = AbilityApi.leveling(access, entity, row.key());
            if (leveling == null || !leveling.hasOnLearned()) return;

            ActionList onLearned = leveling.onLearned();
            for (int i = 0; i < onLearned.size(); i++)
            {
                if (!(onLearned.at(i) instanceof GrantSkillTree grant)) continue;

                // Trees only: re-paying points would top the player up on every login.
                for (String treeId : grant.trees)
                    if (SkillTreeService.grantTree(store, commandBuffer, entity, treeId)) granted[0]++;
            }
        });

        return granted[0];
    }

    /**
     * Warns once per id about an unloaded tree. The grant still happens, since the asset may load
     * later; the warning catches typos, which the tab strip would otherwise hide.
     */
    private static void warnUnknown(String treeId)
    {
        if (SkillTreeData.getTree(treeId) != null || !WARNED.add(treeId)) return;

        LOGGER.atWarning().log("GrantSkillTree names unknown tree '%s' — granted anyway, but nothing will show"
            + " until an asset by that exact (case-sensitive) name loads", treeId);
    }
}
