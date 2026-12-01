package me.antir.abilityframework.builtin.skillTree.interactions;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.SimpleInstantInteraction;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.skillTree.api.SkillTreeService;

import javax.annotation.Nullable;

/**
 * Opens a skill tree on use — the discipline manual, the technique scroll, the guild token.
 *
 * <pre>
 * "Interactions": { "Primary": { "Interactions": [
 *   { "Type": "GrantSkillTree", "Tree": "Sword" } ] } }
 *
 * { "Type": "GrantSkillTree", "Trees": [ "Sword", "Dagger" ], "Points": 1, "Pool": "Skill" }
 * </pre>
 *
 * <p>The item-side twin of the {@code GrantSkillTree} ability verb, and the reason both exist: a tree
 * arrives EITHER because something was learned — which is the ability layer's moment — or because an
 * object was used, which is not. A manual that teaches a discipline has no ability to hang an
 * {@code OnLearned} block off, and making one up so the grant has somewhere to live would be a
 * phantom entry in the player's library.
 *
 * <p>Fails when every named tree was already held, so an authored {@code "Failed"} branch can keep
 * the item rather than eating it for nothing. Pair with an engine interaction to consume it on
 * success.
 *
 * <p>{@code Points} is the common companion grant: a manual that opens a tree and hands over the
 * first point to spend in it. Omitted (the default) nothing is given, and the tree opens with
 * whatever the reader had already banked.
 */
public class GrantSkillTreeInteraction extends SimpleInstantInteraction
{
    public static final BuilderCodec<GrantSkillTreeInteraction> CODEC = BuilderCodec
        .builder(GrantSkillTreeInteraction.class, GrantSkillTreeInteraction::new, SimpleInstantInteraction.CODEC)
        .append(new KeyedCodec<>("Tree", Codec.STRING),
            (i, v) -> i.tree = v != null ? v : "", i -> i.tree)
        .documentation("Skill tree asset id to grant — the FILENAME, which is case-sensitive.").add()
        .append(new KeyedCodec<>("Trees", Codec.STRING_ARRAY),
            (i, v) -> i.trees = v != null ? v : new String[0], i -> i.trees)
        .documentation("Several ids at once, for a manual that opens a whole family.").add()
        .<Integer>append(new KeyedCodec<>("Points", Codec.INTEGER),
            (i, v) -> i.points = v != null ? Math.max(0, v) : 0, i -> i.points)
        .documentation("Points to hand over alongside the tree. Default 0.").add()
        .append(new KeyedCodec<>("Pool", Codec.STRING),
            (i, v) -> i.pool = v != null ? v : "", i -> i.pool)
        .documentation("Which pool those points go into: \"Skill\" (default) or \"Innate\".").add()
        .build();

    private String tree = "";
    private String[] trees = new String[0];
    private int points;
    private String pool = "";

    @Override
    protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldownHandler)
    {
        Ref<EntityStore> entity = SkillTreeInteractions.user(context);
        if (entity == null)
        {
            SkillTreeInteractions.fail(context);
            return;
        }

        CommandBuffer<EntityStore> commandBuffer = context.getCommandBuffer();

        int granted = 0;
        granted += grant(commandBuffer, entity, this.tree) ? 1 : 0;
        for (String id : this.trees) granted += grant(commandBuffer, entity, id) ? 1 : 0;

        // Nothing new: refuse BEFORE the points, so a second manual cannot be farmed for them.
        if (granted == 0)
        {
            SkillTreeInteractions.fail(context);
            SkillTreeInteractions.tell(commandBuffer, entity, "You already have that discipline.");
            return;
        }

        if (this.points > 0)
            SkillTreeService.givePoints(commandBuffer.getStore(), commandBuffer, entity, this.pool, this.points);
    }

    /** One id, through the service so the tab strip, the sweep and the free roots all keep in step. */
    private static boolean grant(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity, @Nullable String treeId)
    {
        if (treeId == null || treeId.isEmpty()) return false;
        return SkillTreeService.grantTree(commandBuffer.getStore(), commandBuffer, entity, treeId);
    }
}
