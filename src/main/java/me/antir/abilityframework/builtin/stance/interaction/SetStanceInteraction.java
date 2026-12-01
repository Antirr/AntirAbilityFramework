package me.antir.abilityframework.builtin.stance.interaction;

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
import me.antir.abilityframework.builtin.stance.api.StanceApi;
import me.antir.abilityframework.builtin.stance.StanceModule;
import me.antir.abilityframework.builtin.stance.data.StanceRegistry;
import me.antir.abilityframework.builtin.stance.data.Stance;

import javax.annotation.Nullable;

/**
 * Puts the presser in a {@link Stance}, or moves them along one.
 *
 * <pre>
 * // straight in
 * { "Type": "SetStance", "Stance": "Combat" }
 * // in and back out on the same key, which is what a mode TOGGLE is
 * { "Type": "SetStance", "Stance": "Combat", "Off": "Default" }
 * // round the ring the stances themselves declare, entering at Stance when in none
 * { "Type": "SetStance", "Cycle": true, "Stance": "Technique" }
 * </pre>
 *
 * <p>It writes one string on a component and nothing else. The overrides, the loadout focus and the
 * animation set are all {@code StanceSystems.Reconcile}'s, off that component's own state on the
 * next tick, so this interaction cannot be out of step with a relog, an item swap or a hot reload,
 * and there is no exit sequence here for anyone to forget.
 *
 * <h2>Why the echo guard</h2>
 * A key already held when its binding changes fires that binding by itself, and a stance key is one
 * of the worst places for that: the phantom press would silently re-point every other key on the
 * kit. So this asks the host's press gate first, exactly as the cast and the bar cycle do.
 */
public class SetStanceInteraction extends SimpleInstantInteraction
{
    public static final BuilderCodec<SetStanceInteraction> CODEC = BuilderCodec
        .builder(SetStanceInteraction.class, SetStanceInteraction::new, SimpleInstantInteraction.CODEC)
        .append(new KeyedCodec<>("Stance", Codec.STRING),
            (i, v) -> i.stance = v != null ? v : "", i -> i.stance.isEmpty() ? null : i.stance)
        .documentation("The stance to enter. With Cycle it is the stance entered from no stance instead, "
            + "which is how one key is both the way round the ring and the way in.").add()
        .append(new KeyedCodec<>("Off", Codec.STRING),
            (i, v) -> i.off = v != null ? v : "", i -> i.off.isEmpty() ? null : i.off)
        .documentation("Pressing while already in Stance goes here instead, which makes the key a toggle. "
            + "Omit for a key that only ever enters; write the resting stance for a mode toggle.").add()
        .append(new KeyedCodec<>("Cycle", Codec.BOOLEAN),
            (i, v) -> i.cycle = v != null && v, i -> i.cycle ? Boolean.TRUE : null)
        .documentation("Move to the stance the current one names as its Next, rather than to Stance. The order "
            + "lives in the stance assets, so one root serves every stance.").add()
        .append(new KeyedCodec<>("Notify", Codec.BOOLEAN),
            (i, v) -> i.notify = v == null || v, i -> i.notify)
        .documentation("Tell a player which stance they are now in, using the stance's Display name. Default true; "
            + "turn it off for a stance change that is part of something else the player can already see.").add()
        .build();

    private String stance = "";
    private String off = "";
    private boolean cycle;
    private boolean notify = true;

    @Override
    protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldownHandler)
    {
        Ref<EntityStore> entity = StanceInteractions.user(context);
        if (entity == null)
        {
            StanceInteractions.fail(context);
            return;
        }

        CommandBuffer<EntityStore> commandBuffer = context.getCommandBuffer();

        // Same echo guard as CastAbilityInteraction: a key already down when its binding changed must
        // not move the presser to a stance they never asked for.
        if (StanceModule.pressGate().blocked(context, commandBuffer, entity, type))
        {
            StanceInteractions.fail(context);
            return;
        }

        long tick = StanceInteractions.tick(commandBuffer);
        String landed;
        if (this.cycle)
        {
            landed = StanceApi.cycle(commandBuffer, entity, tick, this.stance);
        }
        else if (this.stance.isEmpty())
        {
            StanceApi.clear(commandBuffer, entity);
            landed = StanceApi.NONE;
        }
        else if (!this.off.isEmpty())
        {
            landed = StanceApi.toggle(commandBuffer, entity, tick, this.stance, this.off);
        }
        else
        {
            // A press that re-enters the stance already in force has done what it was asked to, so
            // the return value of set() is not the test. What IS a failure is naming a stance that
            // does not exist, because that is a typo in content rather than a no-op.
            StanceApi.set(commandBuffer, entity, tick, this.stance);
            landed = StanceApi.current(commandBuffer, entity);
        }

        if (!this.cycle && !this.stance.isEmpty() && StanceRegistry.of(this.stance) == null)
        {
            StanceInteractions.fail(context);
            return;
        }

        if (this.notify) announce(commandBuffer, entity, landed);
    }

    private static void announce(CommandBuffer<EntityStore> commandBuffer, Ref<EntityStore> entity,
                                 @Nullable String landed)
    {
        Stance stance = StanceRegistry.of(landed);
        StanceInteractions.tell(commandBuffer, entity, stance != null ? stance.display() : "No stance");
    }
}
