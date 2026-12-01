package me.antir.abilityframework.builtin.ability7.builtin.skilltree.effect;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.asset.A7AbilityAsset;
import me.antir.abilityframework.builtin.ability7.asset.A7ModifierAsset;
import me.antir.abilityframework.builtin.ability7.compile.CompiledModifier;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.core.progression.Progression;
import me.antir.abilityframework.builtin.ability7.runtime.Bake;
import me.antir.abilityframework.builtin.skillTree.data.effect.ISkillNodeEffect;
import me.antir.abilityframework.builtin.skillTree.data.effect.SkillEffects;
import me.antir.abilityframework.builtin.skillTree.data.nodes.ISkillNode;

import javax.annotation.Nullable;

/**
 * What a skill node can do to ability7 abilities. Each goes through {@link Progression}, so a node
 * that teaches or levels an ability runs that ability's {@code OnLearned} / {@code OnLevelUp} and
 * notices exactly as play would. They run inside the node-unlock event, so every write goes through
 * the command buffer.
 *
 * <pre>
 * { "Type": "A7Learn", "Ability": "A7_Pull_Orb", "Level": 1, "Equip": true }
 * { "Type": "A7GrantXp", "Ability": "A7_Pull_Orb", "Amount": 200 }
 * { "Type": "A7LevelGrant", "Ability": "A7_Pull_Orb", "Amount": 1 }      (or "ToLevel": 5; never demotes)
 * { "Type": "A7Modifier", "Modifier": "A7_Orb_Heavy", "Stacks": 1 }         (stacks follow the node's rank)
 * </pre>
 */
public final class A7NodeEffects
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    private A7NodeEffects() {}

    public static void register()
    {
        ISkillNodeEffect.CODEC
            .register("A7Learn", Learn.class, Learn.CODEC)
            .register("A7GrantXp", GrantXp.class, GrantXp.CODEC)
            .register("A7LevelGrant", LevelGrant.class, LevelGrant.CODEC)
            .register("A7Modifier", Modifier.class, Modifier.CODEC);
    }

    private static boolean exists(@Nullable String abilityId, ISkillNode node)
    {
        if (abilityId != null && !abilityId.isEmpty() && A7AbilityAsset.getAssetMap().getAsset(abilityId) != null) return true;
        LOGGER.atWarning().log("[SkillTree] node '%s' names ability7 ability '%s', which no asset defines; nothing was granted",
            SkillEffects.nodeName(node), abilityId);
        return false;
    }

    // ======================== A7Learn ========================
    /** Teaches the ability, bypassing its {@code Unlock}. Not taken back when the tree is revoked: the player kept using it. */
    public static final class Learn implements ISkillNodeEffect
    {
        public static final BuilderCodec<Learn> CODEC = BuilderCodec.builder(Learn.class, Learn::new)
            .append(new KeyedCodec<>("Ability", Codec.STRING), (e, v) -> e.ability = v, e -> e.ability).add()
            .append(new KeyedCodec<>("Level", Codec.INTEGER), (e, v) -> e.level = v != null ? v : 1, e -> e.level).add()
            .append(new KeyedCodec<>("Equip", Codec.BOOLEAN), (e, v) -> e.equip = v != null && v, e -> e.equip).add()
            .build();

        private String ability;
        private int level = 1;
        private boolean equip;

        @Nullable
        public String getAbility() {
            return ability;
        }

        public int getLevel() {
            return Math.max(1, level);
        }

        @Override
        public void apply(Ref<EntityStore> ref, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, ISkillNode node)
        {
            if (exists(ability, node)) Progression.learn(store, commandBuffer, ref, ability, Math.max(1, level), equip, null);
        }

        @Nullable
        @Override
        public String describe() {
            return ability == null ? null : "Learn " + ability + (level > 1 ? " at level " + level : "");
        }
    }

    // ======================== A7GrantXp ========================
    public static final class GrantXp implements ISkillNodeEffect
    {
        public static final BuilderCodec<GrantXp> CODEC = BuilderCodec.builder(GrantXp.class, GrantXp::new)
            .append(new KeyedCodec<>("Ability", Codec.STRING), (e, v) -> e.ability = v, e -> e.ability).add()
            .append(new KeyedCodec<>("Amount", Codec.FLOAT), (e, v) -> e.amount = v != null ? v : 0f, e -> e.amount).add()
            .build();

        private String ability;
        private float amount;

        @Nullable
        public String getAbility() {
            return ability;
        }

        public float getAmount() {
            return amount;
        }

        @Override
        public void apply(Ref<EntityStore> ref, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, ISkillNode node)
        {
            if (exists(ability, node)) Progression.grantXp(store, commandBuffer, ref, ability, amount);
        }

        @Nullable
        @Override
        public String describe() {
            return ability == null ? null : "+" + Math.round(amount) + " " + ability + " experience";
        }
    }

    // ======================== A7LevelGrant ========================
    /** Levels outright: {@code Amount} adds, {@code ToLevel} raises to; neither demotes. Only an ability already learned. */
    public static final class LevelGrant implements ISkillNodeEffect
    {
        public static final BuilderCodec<LevelGrant> CODEC = BuilderCodec.builder(LevelGrant.class, LevelGrant::new)
            .append(new KeyedCodec<>("Ability", Codec.STRING), (e, v) -> e.ability = v, e -> e.ability).add()
            .append(new KeyedCodec<>("Amount", Codec.INTEGER), (e, v) -> e.amount = v != null ? v : 1, e -> e.amount).add()
            .append(new KeyedCodec<>("ToLevel", Codec.INTEGER), (e, v) -> e.toLevel = v != null ? v : 0, e -> e.toLevel).add()
            .build();

        private String ability;
        private int amount = 1;
        private int toLevel;

        @Nullable
        public String getAbility() {
            return ability;
        }

        public int getAmount() {
            return amount;
        }

        /** The level this raises to, or 0 when it adds {@link #getAmount()} instead. */
        public int getToLevel() {
            return toLevel;
        }

        @Override
        public void apply(Ref<EntityStore> ref, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, ISkillNode node)
        {
            if (!exists(ability, node)) return;
            if (toLevel <= 0)
            {
                Progression.grantLevels(store, commandBuffer, ref, ability, amount);
                return;
            }
            AbilitySet set = Progression.currentSet(store, commandBuffer, ref);
            int slot = set != null ? set.slotOf(ability) : -1;
            if (slot >= 0 && set.get(slot).level < toLevel) Progression.setLevel(store, commandBuffer, ref, ability, toLevel);
        }

        @Nullable
        @Override
        public String describe()
        {
            if (ability == null) return null;
            return toLevel > 0 ? "Raises " + ability + " to level " + toLevel : "+" + amount + " " + ability + (amount == 1 ? " level" : " levels");
        }
    }

    // ======================== A7Modifier ========================
    /**
     * Puts a modifier on: {@code Stacks} per rank bought (rank 3 of a levelable node = 3 x Stacks),
     * capped at the modifier's own MaxStacks. Taken off when the tree is revoked.
     */
    public static final class Modifier implements ISkillNodeEffect
    {
        public static final BuilderCodec<Modifier> CODEC = BuilderCodec.builder(Modifier.class, Modifier::new)
            .append(new KeyedCodec<>("Modifier", Codec.STRING), (e, v) -> e.modifier = v, e -> e.modifier).add()
            .append(new KeyedCodec<>("Stacks", Codec.INTEGER), (e, v) -> e.stacks = v != null ? v : 1, e -> e.stacks).add()
            .build();

        private String modifier;
        private int stacks = 1;

        @Override
        public void apply(Ref<EntityStore> ref, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, ISkillNode node) {
            apply(ref, store, commandBuffer, node, 1);
        }

        @Override
        public void apply(Ref<EntityStore> ref, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, ISkillNode node, int level) {
            set(store, commandBuffer, ref, node, Math.max(1, level) * stacks);
        }

        @Override
        public void remove(Ref<EntityStore> ref, Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, ISkillNode node) {
            set(store, commandBuffer, ref, node, 0);
        }

        private void set(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> ref, ISkillNode node, int want)
        {
            int index = modifier != null ? A7ModifierAsset.getAssetMap().getIndex(modifier) : -1;
            if (index < 0 || index == Integer.MIN_VALUE)
            {
                LOGGER.atWarning().log("[SkillTree] node '%s' names ability7 modifier '%s', which no asset defines", SkillEffects.nodeName(node), modifier);
                return;
            }
            CompiledModifier cm = Ability7.definitions().modifier(index);
            int cap = cm != null ? cm.maxStacks : 1;
            AbilitySet set = want > 0 ? Progression.ensureSet(store, commandBuffer, ref) : Progression.currentSet(store, commandBuffer, ref);
            if (set == null) return;
            set.setModifierStacks(modifier, Math.min(want, cap));
            Bake.bake(set);
        }

        @Nullable
        @Override
        public String describe() {
            return modifier == null ? null : modifier + (stacks > 1 ? " x" + stacks : "");
        }
    }
}
