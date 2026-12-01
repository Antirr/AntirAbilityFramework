package me.antir.abilityframework.builtin.ability7.core.status.combat;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.asset.type.entityeffect.config.EntityEffect;
import com.hypixel.hytale.server.core.entity.effect.EffectControllerComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.npc.NpcAbilities;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.core.status.Held;
import me.antir.abilityframework.builtin.ability7.core.status.Status;
import me.antir.abilityframework.builtin.ability7.runtime.Casts;
import me.antir.abilityframework.builtin.ability7.runtime.EndReason;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * A stun. The status installs the lockout when it lands and lifts it when it leaves, so every way out
 * (deadline, death, {@code ClearStatus}, leaving the world) is a complete dispel.
 *
 * <pre>
 * { "Stun": 1.25 }
 * { "Stun": { "Seconds": "0.5 + 0.1 * Level", "Disarm": false, "Silence": false } }   // a root
 * </pre>
 *
 * <p>Four knobs, all on by default (a stagger is a short stun with only {@code Root}):
 * <ul>
 * <li>{@code Root}: {@code AAF_Rooted}, which holds players and NPCs still.</li>
 * <li>{@code Disarm}: {@code AAF_Disarmed}, every input shut. Players only.</li>
 * <li>{@code Silence}: every Ability7 cast refused ({@code Casts.canCast} answers {@code SILENCED}),
 *     and an NPC's native attacks paused. Reaches both audiences.</li>
 * <li>{@code Interrupt}: ends the victim's running casts once, on arrival.</li>
 * </ul>
 *
 * <p>A second stun on a stunned target keeps whichever deadline is later; a short stagger never cuts a
 * long stun short.
 */
public final class Stunned extends Held
{
    static final String ROOT_EFFECT = "AAF_Rooted";
    static final String DISARM_EFFECT = "AAF_Disarmed";

    boolean root = true;
    boolean disarm = true;
    boolean silence = true;
    boolean interrupt = true;
    long startedTick;

    public static Stunned of(long until, boolean root, boolean disarm, boolean silence, boolean interrupt)
    {
        Stunned s = new Stunned();
        s.until = until;
        s.root = root;
        s.disarm = disarm;
        s.silence = silence;
        s.interrupt = interrupt;
        return s;
    }

    /**
     * A stun from Java (a host's posture break, a parry consequence). Through the command buffer, so it
     * is safe from inside any system.
     */
    public static void apply(CommandBuffer<EntityStore> commands, @Nullable Ref<EntityStore> victim, float seconds,
                             boolean root, boolean disarm, boolean silence, boolean interrupt)
    {
        if (victim == null || !victim.isValid() || seconds <= 0f) return;
        var world = commands.getExternalData().getWorld();
        long until = world.getTick() + Math.max(1L, Math.round(seconds * Math.max(1, world.getTps())));
        Stunned next = of(until, root, disarm, silence, interrupt);
        Stunned previous = commands.getComponent(victim, CombatStatuses.STUNNED.componentType());
        commands.putComponent(victim, CombatStatuses.STUNNED.componentType(), (Stunned) next.replacing(previous));
    }

    @Override
    public Status replacing(@Nullable Status previous)
    {
        if (previous instanceof Stunned p && p.until > until) until = p.until;
        return this;
    }

    public boolean silences() {
        return silence;
    }

    public long startedTick() {
        return startedTick;
    }

    // ======================== INSTALLING AND LIFTING ========================
    @Override
    public void onAttached(@Nonnull Ref<EntityStore> carrier, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commands)
    {
        var world = store.getExternalData().getWorld();
        long now = world.getTick();
        startedTick = now;
        float seconds = until == Long.MAX_VALUE ? 0f : Math.max(0f, (until - now) / (float) Math.max(1, world.getTps()));

        // Before the lockout: a cast's end hooks may place effects of their own.
        if (interrupt) Casts.endAll(store, commands, carrier, EndReason.Interrupted);
        if (root) effect(carrier, commands, ROOT_EFFECT, seconds);
        if (disarm) effect(carrier, commands, DISARM_EFFECT, seconds);
        if (silence)
        {
            rebind(commands, carrier);
            NpcAbilities.pauseAttacks(commands, carrier, seconds > 0f ? seconds : Float.MAX_VALUE);
            NpcAbilities.completeCaePending(commands, carrier);
        }
    }

    @Override
    public void onDetached(@Nonnull Ref<EntityStore> carrier, @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commands)
    {
        if (!carrier.isValid()) return;
        if (root) removeEffect(carrier, commands, ROOT_EFFECT);
        if (disarm) removeEffect(carrier, commands, DISARM_EFFECT);
        if (silence)
        {
            rebind(commands, carrier);
            // Zero: an early end must not leave the pause running.
            NpcAbilities.pauseAttacks(commands, carrier, 0f);
        }
    }

    /** The keys were bound as allowed or refused; the stun changes which. */
    private static void rebind(ComponentAccessor<EntityStore> access, Ref<EntityStore> carrier)
    {
        AbilitySet set = access.getComponent(carrier, Ability7.abilitySetType());
        if (set != null) set.markDirty(AbilitySet.DIRTY_BIND);
    }

    // Indexes looked up per use: a reload reshuffles the effect map.
    private static void effect(Ref<EntityStore> carrier, ComponentAccessor<EntityStore> access, String id, float seconds)
    {
        EffectControllerComponent controller = access.getComponent(carrier, EffectControllerComponent.getComponentType());
        EntityEffect effect = EntityEffect.getAssetMap().getAsset(id);
        if (controller == null || effect == null) return;
        if (seconds > 0f) controller.addEffect(carrier, effect, seconds, effect.getOverlapBehavior(), access);
        else controller.addEffect(carrier, effect, access);
    }

    private static void removeEffect(Ref<EntityStore> carrier, ComponentAccessor<EntityStore> access, String id)
    {
        EffectControllerComponent controller = access.getComponent(carrier, EffectControllerComponent.getComponentType());
        int index = EntityEffect.getAssetMap().getIndex(id);
        if (controller != null && index >= 0 && index != Integer.MIN_VALUE) controller.removeEffect(carrier, index, access);
    }

    @Override
    public Component<EntityStore> clone()
    {
        Stunned s = of(until, root, disarm, silence, interrupt);
        s.startedTick = startedTick;
        return copyHeld(s);
    }

    @Override
    public String toString()
    {
        return "Stunned{until " + until + (root ? ", root" : "") + (disarm ? ", disarm" : "") + (silence ? ", silence" : "")
            + (interrupt ? ", interrupt" : "") + "}";
    }
}
