package me.antir.abilityframework.builtin.skillTree.data.effect;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.api.AbilityApi;
import me.antir.abilityframework.builtin.skillTree.data.nodes.ISkillNode;

import javax.annotation.Nullable;

/**
 * Hands an ability LEVELS outright rather than experience toward them — the node the player buys to
 * skip the grind on a technique they have already unlocked.
 *
 * <p>{@code Amount} adds levels; {@code ToLevel} raises the ability to that level and no further.
 * Both are floors, never demotions: an ability already past the target is left alone, so re-buying a
 * node or re-sweeping a tree on rejoin cannot claw back levels earned since.
 *
 * <p>Only levels an ability the player already knows — pair it with an {@code AbilityUnlock} on the
 * same node (or an earlier one) if the tree is meant to grant the ability too. It reads the same
 * gen-4 library that effect writes; the two were on different generations once and the pair silently
 * did nothing, because the level landed on a row the unlock had never created.
 *
 * <pre>{@code
 * { "Type": "LevelGrant", "AbilityId": "Reverse_Technique", "Amount": 2 }
 * { "Type": "LevelGrant", "AbilityId": "Pull_Orb", "ToLevel": 5 }
 * }</pre>
 */
public class LevelGrantEffect implements ISkillNodeEffect
{
    public static final BuilderCodec<LevelGrantEffect> CODEC;

    private String abilityId;
    private int amount = 1;
    private int toLevel;

    public LevelGrantEffect() {}

    public String getAbilityId() {
        return abilityId;
    }

    public int getAmount() {
        return amount;
    }

    public int getToLevel() {
        return toLevel;
    }

    @Override
    public void apply(Ref<EntityStore> ref, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, ISkillNode node)
    {
        if (this.abilityId == null || this.abilityId.isEmpty()) return;

        // An Ability7 ability by the same id levels there; ToLevel stays a floor, never a demotion.
        if (me.antir.abilityframework.builtin.ability.npc.NpcAbility7.owns(this.abilityId))
        {
            var set = me.antir.abilityframework.builtin.ability7.core.progression.Progression.currentSet(store, commandBuffer, ref);
            int slot = set != null ? set.slotOf(this.abilityId) : -1;
            if (slot < 0) return;
            if (this.toLevel > 0)
            {
                if (set.get(slot).level < this.toLevel)
                    me.antir.abilityframework.builtin.ability7.core.progression.Progression.setLevel(store, commandBuffer, ref, this.abilityId, this.toLevel);
            }
            else me.antir.abilityframework.builtin.ability7.core.progression.Progression.grantLevels(store, commandBuffer, ref, this.abilityId, this.amount);
            return;
        }

        long tick = SkillEffects.effectTick(commandBuffer);
        int tps = SkillEffects.effectTps(commandBuffer);

        // ToLevel wins when both are authored: an absolute target and a relative bump cannot both be
        // honoured, and the absolute one is the stricter promise. Neither demotes — setLevel refuses
        // to lower, and grantLevels only adds.
        if (this.toLevel > 0) AbilityApi.setLevel(commandBuffer, ref, tick, tps, this.abilityId, this.toLevel);
        else AbilityApi.grantLevels(commandBuffer, ref, tick, tps, this.abilityId, this.amount);
    }

    // No remove(): levels are experience made permanent. Revoking the tree does not un-teach what the
    // player has been practising with since, the same reason XpGrant is not reversible either.

    @Nullable
    @Override
    public String describe()
    {
        if (this.abilityId == null || this.abilityId.isEmpty()) return null;
        return this.toLevel > 0
                ? "Raises " + this.abilityId + " to level " + this.toLevel
                : "+" + this.amount + " " + this.abilityId + (this.amount == 1 ? " level" : " levels");
    }

    static
    {
        CODEC = BuilderCodec.builder(LevelGrantEffect.class, LevelGrantEffect::new)
                .append(new KeyedCodec<>("AbilityId", Codec.STRING), (e, v) -> e.abilityId = v, e -> e.abilityId)
                .documentation("Ability to level. Must already be known — this grants levels, not the ability.").add()
                .append(new KeyedCodec<>("Amount", Codec.INTEGER), (e, v) -> e.amount = v != null ? v : 1, e -> e.amount)
                .documentation("Levels to ADD (default 1). Ignored when ToLevel is set.").add()
                .append(new KeyedCodec<>("ToLevel", Codec.INTEGER), (e, v) -> e.toLevel = v != null ? v : 0, e -> e.toLevel)
                .documentation("Raise the ability TO this level, never demoting one already higher.").add()
                .build();
    }
}
