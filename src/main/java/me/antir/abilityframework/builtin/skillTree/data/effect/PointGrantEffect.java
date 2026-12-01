package me.antir.abilityframework.builtin.skillTree.data.effect;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.skillTree.components.SkillTreeComponent;
import me.antir.abilityframework.builtin.skillTree.data.nodes.ISkillNode;

import javax.annotation.Nullable;

/**
 * Pays POINTS into one of the player's pools when the rank is bought.
 *
 * <p>The shape this exists for is a tree whose head is an investment rather than a perk: the head is
 * bought with ordinary skill points ({@code "Points": "Skill"} on the node) and pays out innate
 * points, which are the only currency the branches beneath it accept. Committing to a technique is
 * then a real trade — general progress spent to buy specialist progress — instead of two unrelated
 * currencies that happen to sit in the same window.
 *
 * <p>Reversed on remove, so a refund or a data edit cannot mint points. The subtraction is floored
 * at zero by the pool itself, so a player who has already spent the grant simply keeps what they
 * built with it rather than going into debt.
 *
 * <pre>{@code
 * { "Type": "PointGrant", "Pool": "Innate", "Amount": 2 }
 * }</pre>
 */
public class PointGrantEffect implements ISkillNodeEffect
{
    public static final BuilderCodec<PointGrantEffect> CODEC;

    private String pool = SkillTreeComponent.POOL_INNATE;
    private int amount;

    public PointGrantEffect() {}

    public String getPool() {
        return pool;
    }

    public int getAmount() {
        return amount;
    }

    @Override
    public void apply(Ref<EntityStore> ref, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, ISkillNode node) {
        apply(ref, store, commandBuffer, node, 1);
    }

    @Override
    public void apply(Ref<EntityStore> ref, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, ISkillNode node, int level)
    {
        if (amount <= 0) return;

        SkillTreeComponent progress = progress(ref, store, commandBuffer);
        if (progress == null) return;

        progress.grantPointsIn(SkillTreeComponent.normalisePool(pool), amount);
    }

    @Override
    public void remove(Ref<EntityStore> ref, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, ISkillNode node) {
        remove(ref, store, commandBuffer, node, 1);
    }

    @Override
    public void remove(Ref<EntityStore> ref, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, ISkillNode node, int level)
    {
        if (amount <= 0) return;

        SkillTreeComponent progress = progress(ref, store, commandBuffer);
        if (progress == null) return;

        progress.spendPointsIn(SkillTreeComponent.normalisePool(pool), amount);
    }

    @Nullable
    @Override
    public String describe()
    {
        if (amount <= 0) return null;
        return "+" + amount + " " + (SkillTreeComponent.POOL_INNATE.equals(SkillTreeComponent.normalisePool(pool)) ? "Innate Points" : "Skill Points");
    }

    @Nullable
    private static SkillTreeComponent progress(Ref<EntityStore> ref, Store<EntityStore> store, @Nullable CommandBuffer<EntityStore> commandBuffer)
    {
        return commandBuffer != null
                ? commandBuffer.getComponent(ref, SkillTreeComponent.getComponentType())
                : store.getComponent(ref, SkillTreeComponent.getComponentType());
    }

    static
    {
        CODEC = BuilderCodec.builder(PointGrantEffect.class, PointGrantEffect::new)
                .append(new KeyedCodec<>("Pool", Codec.STRING), (e, v) -> e.pool = v != null ? v : SkillTreeComponent.POOL_INNATE, e -> e.pool)
                .documentation("Innate (default) or Skill — which pool the points land in.").add()
                .append(new KeyedCodec<>("Amount", Codec.INTEGER), (e, v) -> e.amount = v != null ? v : 0, e -> e.amount)
                .documentation("How many points this rank pays out.").add()
                .build();
    }
}
