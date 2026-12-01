package me.antir.abilityframework.builtin.skillTree.data.effect;

import me.antir.abilityframework.builtin.skillTree.data.nodes.ISkillNode;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.api.AbilityApi;

import javax.annotation.Nullable;

/**
 * Banks experience on an ability the player already knows, levelling it if the curve allows.
 *
 * <pre>{@code
 * { "Type": "XpGrant", "TargetAbilityId": "Domain_Refinement", "Amount": 400 }
 * }</pre>
 *
 * <p>Reads the same gen-4 library {@code AbilityUnlock} and {@code LevelGrant} write. Silently does
 * nothing for an ability the entity has not learned or one with no {@code Leveling} curve — which is
 * the framework's rule for every experience grant, not something this effect decides.
 */
public class XpGrantEffect implements ISkillNodeEffect
{
    public static final BuilderCodec<XpGrantEffect> CODEC;

    private String targetAbilityId;
    private int amount;

    public XpGrantEffect() {}

    public XpGrantEffect(String targetAbilityId, int amount)
    {
        this.targetAbilityId = targetAbilityId;
        this.amount = amount;
    }

    public String getTargetAbilityId() { return targetAbilityId; }
    public int getAmount() { return amount; }

    @Override
    public void apply(Ref<EntityStore> ref, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, ISkillNode node)
    {
        if (this.targetAbilityId == null || this.targetAbilityId.isEmpty()) return;

        AbilityApi.grantExperience(commandBuffer, ref, SkillEffects.effectTick(commandBuffer),
            SkillEffects.effectTps(commandBuffer), this.targetAbilityId, this.amount);
    }

    @Nullable
    @Override
    public String describe()
    {
        if (this.targetAbilityId == null || this.targetAbilityId.isEmpty()) return null;
        return "+" + this.amount + " " + this.targetAbilityId + " experience";
    }

    static
    {
        CODEC = BuilderCodec.builder(XpGrantEffect.class, XpGrantEffect::new)
                .append(new KeyedCodec<>("TargetAbilityId", Codec.STRING), (e, v) -> e.targetAbilityId = v, e -> e.targetAbilityId)
                .documentation("Ability to bank experience on, by its gen-4 asset id. Must already be known.").add()
                .append(new KeyedCodec<>("Amount", Codec.INTEGER), (e, v) -> e.amount = v != null ? v : 0, e -> e.amount)
                .documentation("Experience to bank.").add()
                .build();
    }
}
