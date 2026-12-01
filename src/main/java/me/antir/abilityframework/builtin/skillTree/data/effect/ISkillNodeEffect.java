package me.antir.abilityframework.builtin.skillTree.data.effect;

import com.hypixel.hytale.codec.lookup.CodecMapCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.skillTree.data.nodes.ISkillNode;

import javax.annotation.Nullable;

public interface ISkillNodeEffect
{
    CodecMapCodec<ISkillNodeEffect> CODEC = new CodecMapCodec<>("Type", false);

    void apply(Ref<EntityStore> ref, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, ISkillNode node);

    /**
     * Rank-aware apply — what the runtime actually calls. The default forwards to the rank-blind
     * {@link #apply}, so an effect that does not care which rank bought it implements only that one.
     *
     * <p>An effect that installs something KEYED (an attribute modifier, say) must override this and
     * fold {@code level} into its key. A levelable node authors a separate effect instance per rank,
     * but both instances see the same {@link ISkillNode}: key off the node alone and rank 2 REPLACES
     * rank 1 instead of stacking on it.
     */
    default void apply(Ref<EntityStore> ref, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                       ISkillNode node, int level)
    {
        apply(ref, store, commandBuffer, node);
    }

    /**
     * Undoes {@link #apply}, used when a whole TREE is revoked from an entity. Ranks are never
     * individually refunded — a levelable node's ranks stack and are removed together with the tree.
     *
     * <p>Default is a no-op: an effect that cannot be cleanly reversed (a granted experience award,
     * say) should leave this alone rather than pretend. Effects that are source-keyed
     * ({@code ModifierUnlock}) or idempotent to remove should override it.
     */
    default void remove(Ref<EntityStore> ref, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, ISkillNode node) {}

    /** Rank-aware remove; mirrors {@link #apply(Ref, Store, CommandBuffer, ISkillNode, int)}. */
    default void remove(Ref<EntityStore> ref, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                        ISkillNode node, int level)
    {
        remove(ref, store, commandBuffer, node);
    }

    /**
     * One line of player-facing text for a node that authored no {@code Description}, or null to let
     * the surface fall back to its own wording. Lets a new effect type describe itself instead of the
     * UI growing another {@code instanceof} branch for it.
     */
    @Nullable
    default String describe() {
        return null;
    }
}
