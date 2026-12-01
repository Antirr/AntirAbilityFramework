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
import me.antir.abilityframework.builtin.skillTree.components.SkillTreeComponent;

/**
 * Hands over skill points on use — the tome of insight, the quest reward, the level-up consumable.
 *
 * <pre>
 * "Interactions": { "Primary": { "Interactions": [
 *   { "Type": "GiveSkillTreePoints", "Amount": 1 } ] } }
 *
 * { "Type": "GiveSkillTreePoints", "Pool": "Innate", "Amount": 2 }
 * { "Type": "GiveSkillTreePoints", "Tree": "Innate_Limitless", "Amount": 1 }
 * </pre>
 *
 * <h2>Which pool, said two ways</h2>
 * {@code Pool} names it outright — {@code "Skill"} (the default) or {@code "Innate"}. {@code Tree}
 * names a tree and lets {@link SkillTreeComponent#poolFor} derive it, which is what an item written
 * for one discipline actually means: "a point for THIS", not "a point of that kind". Authoring both
 * is the explicit pool winning, because it is the more specific statement.
 *
 * <p>Never refuses on its own: a point can always be banked, whether or not the holder has a tree to
 * spend it in yet. An {@code Amount} of zero or less is an authoring mistake rather than a runtime
 * outcome, so it fails the interaction — a consumable that ate itself and gave nothing back would be
 * indistinguishable from a bug.
 */
public class GiveSkillTreePointsInteraction extends SimpleInstantInteraction
{
    public static final BuilderCodec<GiveSkillTreePointsInteraction> CODEC = BuilderCodec
        .builder(GiveSkillTreePointsInteraction.class, GiveSkillTreePointsInteraction::new, SimpleInstantInteraction.CODEC)
        .<Integer>append(new KeyedCodec<>("Amount", Codec.INTEGER),
            (i, v) -> i.amount = v != null ? v : 1, i -> i.amount)
        .documentation("How many points to hand over. Default 1.").add()
        .append(new KeyedCodec<>("Pool", Codec.STRING),
            (i, v) -> i.pool = v != null ? v : "", i -> i.pool)
        .documentation("Which pool: \"Skill\" (default) or \"Innate\".").add()
        .append(new KeyedCodec<>("Tree", Codec.STRING),
            (i, v) -> i.tree = v != null ? v : "", i -> i.tree)
        .documentation("Derive the pool from a tree id instead of naming it. Ignored when \"Pool\" is set.").add()
        .build();

    private int amount = 1;
    private String pool = "";
    private String tree = "";

    @Override
    protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldownHandler)
    {
        Ref<EntityStore> entity = SkillTreeInteractions.user(context);
        if (entity == null || this.amount <= 0)
        {
            SkillTreeInteractions.fail(context);
            return;
        }

        CommandBuffer<EntityStore> commandBuffer = context.getCommandBuffer();
        String target = !this.pool.isEmpty() ? this.pool : SkillTreeComponent.poolFor(this.tree);

        SkillTreeService.givePoints(commandBuffer.getStore(), commandBuffer, entity, target, this.amount);
        SkillTreeInteractions.tell(commandBuffer, entity, "+" + this.amount + " "
            + (SkillTreeComponent.POOL_INNATE.equals(SkillTreeComponent.normalisePool(target)) ? "innate" : "skill")
            + (this.amount == 1 ? " point." : " points."));
    }
}
