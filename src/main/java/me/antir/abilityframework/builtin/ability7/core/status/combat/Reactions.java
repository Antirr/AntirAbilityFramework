package me.antir.abilityframework.builtin.ability7.core.status.combat;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.runtime.A7World;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import me.antir.abilityframework.builtin.ability7.runtime.Hook;

import javax.annotation.Nullable;

/**
 * The hooks a defence runs when it answers a hit, compiled with the op that raised it. They run on the
 * defender in the frame of the ability that raised the defence (its params, level and vars), with the
 * attacker as the starting target and the hit readable as {@code Hit.Amount}, {@code Hit.Removed},
 * {@code Hit.Timing} and {@code Hit.Angle}.
 *
 * <p>This is where gen-4's {@code Blocked}/{@code Parried}/{@code Pierced} signals and its
 * {@code Exposes}/{@code Riposte}/{@code Clears} fields went: a riposte is a {@code Status} on
 * {@code Self} in {@code OnParry}, an exposed attacker a {@code Status} on the target. Their writes are
 * sinks, flushed after the hit, so a riposte can never be spent by damage the parry itself caused.
 */
public record Reactions(int abilityIndex, Hook onBlock, Hook onBreak, Hook onParry, Hook onPierced)
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    public static final Reactions NONE = new Reactions(-1, Hook.EMPTY, Hook.EMPTY, Hook.EMPTY, Hook.EMPTY);

    static void run(Hook hook, Store<EntityStore> store, CommandBuffer<EntityStore> commands, Ref<EntityStore> defender,
                    @Nullable Ref<EntityStore> attacker, int abilityIndex, float amount, float removed, float timing, float angle)
    {
        if (hook.isEmpty() || defender == null || !defender.isValid()) return;
        A7World world = store.getResource(Ability7.worldType());
        EffectContext ctx = world.acquire();
        try
        {
            AbilitySet set = commands.getComponent(defender, Ability7.abilitySetType());
            int slot = set != null && abilityIndex >= 0 ? set.slotOf(abilityIndex) : -1;
            if (slot >= 0) ctx.castFrame(store, commands, defender, set, slot, null, null, -1);
            else ctx.bareFrame(store, commands, defender);
            ctx.hit(amount, removed, timing, angle);
            ctx.clearTargets();
            if (attacker != null) ctx.addTarget(attacker);
            hook.runPreselected(ctx);
        }
        catch (RuntimeException e)
        {
            LOGGER.atWarning().withCause(e).log("[ability7] defence hook failed");
        }
        finally
        {
            world.release(ctx);
        }
    }
}
