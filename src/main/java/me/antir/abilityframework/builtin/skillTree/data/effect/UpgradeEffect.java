package me.antir.abilityframework.builtin.skillTree.data.effect;

import me.antir.abilityframework.builtin.skillTree.data.nodes.ISkillNode;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

public class UpgradeEffect implements ISkillNodeEffect
{
    public static final BuilderCodec<UpgradeEffect> CODEC;

    public UpgradeEffect() {}

    @Override
    public void apply(Ref<EntityStore> ref, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, ISkillNode node)
    {
        // Node is already tracked in SkillTreeComponent.unlockedNodeIds before this effect fires.
    }

    static
    {
        CODEC = BuilderCodec.builder(UpgradeEffect.class, UpgradeEffect::new).build();
    }
}
