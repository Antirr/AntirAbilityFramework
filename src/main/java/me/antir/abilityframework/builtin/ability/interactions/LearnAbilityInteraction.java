package me.antir.abilityframework.builtin.ability.interactions;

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
import me.antir.abilityframework.builtin.ability.api.AbilityApi;
import me.antir.abilityframework.builtin.ability.components.AbilityUnlocksComponent;
import me.antir.abilityframework.builtin.ability.data.item.ItemAbilities;
import me.antir.abilityframework.builtin.ability.components.AbilityStorageComponent;
import me.antir.abilityframework.builtin.ability.data.unlock.RequirementContext;
import me.antir.abilityframework.builtin.ability.data.unlock.UnlockGate;
import me.antir.abilityframework.builtin.ability.data.unlock.Unlocking;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Teaches an ability on use: the scroll, the tome, the technique scrap.
 *
 * <pre>
 * { "Type": "LearnAbility", "Ability": "Fire_Ball", "Level": 1 }
 * </pre>
 *
 * <ul>
 * <li>Fails when the user already knows it (or already holds a waiting claim), so a {@code "Failed"}
 *     branch can keep the item. Pair with an engine interaction to consume it on success.</li>
 * <li>{@code "Source"}: record a revocable claim under that name instead of the reader's own.</li>
 * <li>Unmet {@code Unlock} gate, default: the reader is claimed and the ability arrives when they
 *     qualify (the item is spent). {@code "ClaimWhenLocked": false}: fail instead.
 *     {@code "Force": true}: waive the gate and open every gated move, silently (no unlock hooks).</li>
 * </ul>
 */
public class LearnAbilityInteraction extends SimpleInstantInteraction
{
    public static final BuilderCodec<LearnAbilityInteraction> CODEC = BuilderCodec
        .builder(LearnAbilityInteraction.class, LearnAbilityInteraction::new, SimpleInstantInteraction.CODEC)
        .append(new KeyedCodec<>("Ability", Codec.STRING),
            (i, v) -> i.ability = v != null ? v : "", i -> i.ability)
        .documentation("The ability id to teach; left out, the item's own AAF_Ability declaration.").add()
        .<Integer>append(new KeyedCodec<>("Level", Codec.INTEGER),
            (i, v) -> i.level = v != null ? Math.max(1, v) : 1, i -> i.level)
        .documentation("Level to teach at; never lowers an ability already known higher. Default 1.").add()
        .append(new KeyedCodec<>("Source", Codec.STRING),
            (i, v) -> i.source = v, i -> i.source)
        .documentation("Record a revocable claim under this name instead of the reader's own.").add()
        .<Boolean>append(new KeyedCodec<>("Force", Codec.BOOLEAN),
            (i, v) -> i.force = v != null && v, i -> i.force)
        .documentation("Waive the ability's Unlock gate and open every gated move with it. Default false.").add()
        .<Boolean>append(new KeyedCodec<>("ClaimWhenLocked", Codec.BOOLEAN),
            (i, v) -> i.claimWhenLocked = v == null || v, i -> i.claimWhenLocked)
        .documentation("With an unmet Unlock gate: true records a claim and spends the item, false fails"
            + " so a \"Failed\" branch can keep it. Default true. Ignored when Force is set.").add()
        .build();

    private String ability = "";
    private int level = 1;
    @Nullable
    private String source;
    private boolean force;
    private boolean claimWhenLocked = true;

    @Override
    protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldownHandler)
    {
        Ref<EntityStore> entity = AbilityInteractions.user(context);
        if (entity == null)
        {
            AbilityInteractions.fail(context);
            return;
        }

        // Empty Ability means the held item's own AAF_Ability declaration.
        String ability = !this.ability.isEmpty() ? this.ability : ItemAbilities.declaredIdOf(context.getHeldItem());
        if (ability == null || ability.isEmpty())
        {
            AbilityInteractions.fail(context);
            return;
        }

        CommandBuffer<EntityStore> commandBuffer = context.getCommandBuffer();
        long tick = AbilityInteractions.tick(commandBuffer);

        // An Ability7 ability by the same id is learned there (a study item outlives its ability's move between frameworks).
        if (me.antir.abilityframework.builtin.ability.npc.NpcAbility7.owns(ability))
        {
            var store = commandBuffer.getStore();
            var set = me.antir.abilityframework.builtin.ability7.core.progression.Progression.currentSet(store, commandBuffer, entity);
            if (set != null && set.slotOf(ability) >= 0)
            {
                AbilityInteractions.fail(context);
                AbilityInteractions.tell(commandBuffer, entity, "You already know " + ability + ".");
                return;
            }
            if (me.antir.abilityframework.builtin.ability7.core.progression.Progression.learn(store, commandBuffer, entity, ability,
                Math.max(1, this.level), false, null) < 0)
            {
                AbilityInteractions.fail(context);
                return;
            }
            AbilityInteractions.tell(commandBuffer, entity, "Learned " + ability + ".");
            return;
        }

        // Resolved, never ensured: a merely claimed reader must not be left with an empty library.
        AbilityStorageComponent storage = commandBuffer.getComponent(entity, AbilityStorageComponent.getComponentType());

        // Checked up front: learn() is idempotent and its return cannot answer "was this new".
        if (storage != null && storage.knows(ability))
        {
            AbilityInteractions.fail(context);
            AbilityInteractions.tell(commandBuffer, entity, "You already know " + ability + ".");
            return;
        }

        // A waiting claim counts as known, unless this tome forces (then it resolves the wait).
        AbilityUnlocksComponent unlocks = commandBuffer.getComponent(entity, AbilityUnlocksComponent.getComponentType());
        if (!this.force && unlocks != null && unlocks.isWaiting(ability))
        {
            AbilityInteractions.fail(context);
            AbilityInteractions.tell(commandBuffer, entity,
                "You have already been promised " + ability + ", but are not ready for it.");
            return;
        }

        if (this.force)
        {
            AbilityApi.grant(commandBuffer, entity, tick, ability, this.level, this.source);
            AbilityInteractions.tell(commandBuffer, entity, "Learned " + ability + ".");
            return;
        }

        // Refused before the learn, so no claim is recorded for an item the author wants kept.
        UnlockGate gate = Unlocking.gateOf(ability);
        if (!this.claimWhenLocked && !gate.isOpen()
            && !gate.isMet(new RequirementContext().begin(commandBuffer, entity, tick)))
        {
            AbilityInteractions.fail(context);
            AbilityInteractions.tell(commandBuffer, entity, "You are not ready for " + ability
                + " yet — you still need " + describeUnmet(gate, commandBuffer, entity, tick) + ".");
            return;
        }

        // Through the API so an unmet Unlock gate claims rather than learns.
        AbilityApi.learn(commandBuffer, entity, tick, ability, this.level, this.source);

        storage = commandBuffer.getComponent(entity, AbilityStorageComponent.getComponentType());
        AbilityInteractions.tell(commandBuffer, entity, storage != null && storage.knows(ability)
            ? "Learned " + ability + "."
            : "You are not ready for " + ability + " yet, but it will come to you: "
                + describeUnmet(gate, commandBuffer, entity, tick) + ".");
    }

    /** What the gate is still waiting on, as one clause. */
    private static String describeUnmet(UnlockGate gate, CommandBuffer<EntityStore> commandBuffer,
                                        Ref<EntityStore> entity, long tick)
    {
        List<String> unmet = gate.unmet(new RequirementContext().begin(commandBuffer, entity, tick));
        return unmet.isEmpty() ? "something you do not yet have" : String.join(", ", unmet);
    }
}
