package me.antir.abilityframework.builtin.ability7.core.progression;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.InteractionState;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.SimpleInstantInteraction;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.asset.A7AbilityAsset;

import javax.annotation.Nullable;

/**
 * Progression on an item's use: a manual that teaches, a scroll of experience, a relic that lets you
 * "witness" a technique without surviving it, a trigger raised by a shrine. Each one Fails (so an
 * authored {@code Failed} branch can keep the item) when it changes nothing.
 *
 * <pre>
 * { "Type": "A7Learn", "Ability": "A7_Domain_Field", "Level": 1, "Equip": true }
 * { "Type": "A7GrantXp", "Ability": "A7_Pull_Orb", "Amount": 250 }
 * { "Type": "A7Witness", "Ability": "A7_Domain_Field", "Times": 1 }
 * { "Type": "A7Trigger", "Trigger": "NearDeath" }
 * </pre>
 */
public final class ProgressInteractions
{
    private ProgressInteractions() {}

    @Nullable
    private static Ref<EntityStore> user(InteractionContext context)
    {
        Ref<EntityStore> entity = context.getEntity();
        return entity != null && entity.isValid() && context.getCommandBuffer() != null ? entity : null;
    }

    private static void fail(InteractionContext context) {
        context.getState().state = InteractionState.Failed;
    }

    private static boolean known(@Nullable String abilityId) {
        return abilityId != null && !abilityId.isEmpty() && A7AbilityAsset.getAssetMap().getAsset(abilityId) != null;
    }

    // ======================== A7Learn ========================
    public static final class Learn extends SimpleInstantInteraction
    {
        public static final BuilderCodec<Learn> CODEC = BuilderCodec.builder(Learn.class, Learn::new, SimpleInstantInteraction.CODEC)
            .append(new KeyedCodec<>("Ability", Codec.STRING), (i, v) -> i.ability = v, i -> i.ability)
            .documentation("The ability7 ability to teach. Its Unlock is bypassed.").add()
            .append(new KeyedCodec<>("Level", Codec.INTEGER), (i, v) -> i.level = v != null ? v : 1, i -> i.level).add()
            .append(new KeyedCodec<>("Equip", Codec.BOOLEAN), (i, v) -> i.equip = v != null && v, i -> i.equip)
            .documentation("Also put it in the first free loadout slot.").add()
            .append(new KeyedCodec<>("Message", Codec.STRING), (i, v) -> i.message = v, i -> i.message)
            .documentation("Shown with the learn notice.").add()
            .build();

        private String ability;
        private int level = 1;
        private boolean equip;
        private String message;

        @Override
        protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldownHandler)
        {
            Ref<EntityStore> entity = user(context);
            CommandBuffer<EntityStore> commands = context.getCommandBuffer();
            if (entity == null || !known(ability))
            {
                fail(context);
                return;
            }
            var set = Progression.currentSet(commands.getStore(), commands, entity);
            if (set != null && set.slotOf(ability) >= 0)
            {
                fail(context);
                return;
            }
            Progression.learn(commands.getStore(), commands, entity, ability, Math.max(1, level), equip, message);
        }
    }

    // ======================== A7GrantXp ========================
    public static final class GrantXp extends SimpleInstantInteraction
    {
        public static final BuilderCodec<GrantXp> CODEC = BuilderCodec.builder(GrantXp.class, GrantXp::new, SimpleInstantInteraction.CODEC)
            .append(new KeyedCodec<>("Ability", Codec.STRING), (i, v) -> i.ability = v, i -> i.ability).add()
            .append(new KeyedCodec<>("Amount", Codec.FLOAT), (i, v) -> i.amount = v != null ? v : 0f, i -> i.amount).add()
            .build();

        private String ability;
        private float amount;

        @Override
        protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldownHandler)
        {
            Ref<EntityStore> entity = user(context);
            CommandBuffer<EntityStore> commands = context.getCommandBuffer();
            var set = entity != null ? Progression.currentSet(commands.getStore(), commands, entity) : null;
            int slot = set != null && ability != null ? set.slotOf(ability) : -1;
            if (slot < 0 || amount <= 0f)
            {
                fail(context);
                return;
            }
            var inst = set.get(slot);
            if (inst.resolved != null && inst.level >= inst.resolved.maxLevel)
            {
                fail(context);
                return;
            }
            Progression.grantXp(commands.getStore(), commands, entity, set, slot, amount);
        }
    }

    // ======================== A7Witness ========================
    public static final class Witness extends SimpleInstantInteraction
    {
        public static final BuilderCodec<Witness> CODEC = BuilderCodec.builder(Witness.class, Witness::new, SimpleInstantInteraction.CODEC)
            .append(new KeyedCodec<>("Ability", Codec.STRING), (i, v) -> i.ability = v, i -> i.ability)
            .documentation("Counts as having been on the receiving end of this ability (for Witnessed requirements).").add()
            .append(new KeyedCodec<>("Times", Codec.INTEGER), (i, v) -> i.times = v != null ? v : 1, i -> i.times).add()
            .build();

        private String ability;
        private int times = 1;

        @Override
        protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldownHandler)
        {
            Ref<EntityStore> entity = user(context);
            CommandBuffer<EntityStore> commands = context.getCommandBuffer();
            if (entity == null || !known(ability)
                || !Progression.witness(commands.getStore(), commands, entity, ability, A7AbilityAsset.getAssetMap().getIndex(ability), Math.max(1, times), false))
                fail(context);
        }
    }

    // ======================== A7Trigger ========================
    public static final class Trigger extends SimpleInstantInteraction
    {
        public static final BuilderCodec<Trigger> CODEC = BuilderCodec.builder(Trigger.class, Trigger::new, SimpleInstantInteraction.CODEC)
            .append(new KeyedCodec<>("Trigger", Codec.STRING), (i, v) -> i.trigger = v, i -> i.trigger)
            .documentation("Raises a named unlock trigger (NearDeath, or a host's own) on the user.").add()
            .build();

        private String trigger;

        @Override
        protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldownHandler)
        {
            Ref<EntityStore> entity = user(context);
            CommandBuffer<EntityStore> commands = context.getCommandBuffer();
            if (entity == null || trigger == null || trigger.isEmpty())
            {
                fail(context);
                return;
            }
            Progression.trigger(commands.getStore(), commands, entity, trigger);
        }
    }
}
