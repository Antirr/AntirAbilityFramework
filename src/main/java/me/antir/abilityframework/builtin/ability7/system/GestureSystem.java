package me.antir.abilityframework.builtin.ability7.system;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.dependency.Dependency;
import com.hypixel.hytale.component.dependency.Order;
import com.hypixel.hytale.component.dependency.SystemDependency;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.protocol.MovementStates;
import com.hypixel.hytale.server.core.entity.movement.MovementStatesComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.compile.CompiledAbility;
import me.antir.abilityframework.builtin.ability7.compile.CompiledMove;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.component.CastState;
import me.antir.abilityframework.builtin.ability7.runtime.A7World;
import me.antir.abilityframework.builtin.ability7.runtime.Casts;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import me.antir.abilityframework.builtin.ability7.shell.KeyRouting;

import javax.annotation.Nonnull;
import java.util.Set;

/**
 * Movement gestures as inputs: a move with {@code "Input": "Crouch"} is pressed by going into a crouch,
 * and with {@code "Taps": 2} by two crouches within {@code TapWindow} (Blue Fists). No key reports a
 * crouch, so the server watches the movement state for the moment it goes down. The focused ability is
 * asked first, then every other equipped (or innate) one; the first move whose condition holds and that
 * may cast takes the gesture.
 */
public final class GestureSystem extends EntityTickingSystem<EntityStore>
{
    @Nonnull
    @Override
    public Query<EntityStore> getQuery() {
        return Query.and(Ability7.abilitySetType(), Ability7.castStateType(), MovementStatesComponent.getComponentType());
    }

    @Nonnull
    @Override
    public Set<Dependency<EntityStore>> getDependencies() {
        return Set.of(new SystemDependency<>(Order.BEFORE, Ability7Systems.CastTickSystem.class));
    }

    @Override
    public void tick(float dt, int index, @Nonnull ArchetypeChunk<EntityStore> chunk, @Nonnull Store<EntityStore> store,
                     @Nonnull CommandBuffer<EntityStore> commandBuffer)
    {
        CastState cast = chunk.getComponent(index, Ability7.castStateType());
        MovementStatesComponent mc = chunk.getComponent(index, MovementStatesComponent.getComponentType());
        AbilitySet set = chunk.getComponent(index, Ability7.abilitySetType());
        if (cast == null || mc == null || set == null) return;
        MovementStates m = mc.getMovementStates();
        boolean down = m != null && (m.crouching || m.forcedCrouching);
        boolean edge = down && !cast.crouchHeld;
        cast.crouchHeld = down;
        if (!edge) return;

        long now = store.getExternalData().getWorld().getTick();
        int tps = Math.max(1, store.getExternalData().getWorld().getTps());
        boolean twice = now - cast.crouchTick <= Math.round(Ability7.config().tapWindow() * tps);
        // A third crouch starts over rather than tapping again.
        cast.crouchTick = twice ? Long.MIN_VALUE / 2 : now;
        if (!anyGesture(set)) return;

        Ref<EntityStore> ref = chunk.getReferenceTo(index);
        int focused = KeyRouting.focusMode() ? KeyRouting.focused(set) : -1;
        if (twice && fire(store, commandBuffer, ref, set, cast, focused, 2)) return;
        fire(store, commandBuffer, ref, set, cast, focused, 1);
    }

    private static boolean anyGesture(AbilitySet set)
    {
        for (int s = 0; s < set.count(); s++)
        {
            CompiledAbility ab = set.get(s).resolved;
            if (ab == null) continue;
            for (CompiledMove m : ab.moves)
            {
                if (m.gesture != 0) return true;
            }
        }
        return false;
    }

    /** The focused ability first, then the other claimants; @return whether a move took it */
    private static boolean fire(Store<EntityStore> store, CommandBuffer<EntityStore> cb, Ref<EntityStore> ref, AbilitySet set, CastState cast,
                                int focused, int taps)
    {
        if (focused >= 0 && fireIn(store, cb, ref, set, cast, focused, taps)) return true;
        for (int s = set.count() - 1; s >= 0; s--)
        {
            AbilitySet.Instance inst = set.get(s);
            if (s == focused || inst.resolved == null || !(inst.equipped || inst.resolved.innate)) continue;
            if (fireIn(store, cb, ref, set, cast, s, taps)) return true;
        }
        return false;
    }

    private static boolean fireIn(Store<EntityStore> store, CommandBuffer<EntityStore> cb, Ref<EntityStore> ref, AbilitySet set, CastState cast,
                                  int slot, int taps)
    {
        AbilitySet.Instance inst = set.get(slot);
        A7World world = store.getResource(Ability7.worldType());
        for (CompiledMove m : inst.resolved.moves)
        {
            if (m.gesture != CompiledMove.GESTURE_CROUCH || m.taps != taps || !inst.moveEnabled(m.index)) continue;
            if (m.when != null)
            {
                EffectContext ctx = world.acquire().castFrame(store, cb, ref, set, slot, m, null, -1);
                try
                {
                    if (!m.when.test(ctx)) continue;
                }
                finally
                {
                    world.release(ctx);
                }
            }
            if (Casts.canCast(store, cb, ref, set, cast, slot, m.index) != Casts.Refusal.NONE) continue;
            Casts.trace("gesture crouch x%d -> %s/%s", taps, inst.id, m.name);
            return Casts.press(store, cb, ref, slot, m.index, CastState.DRIVER_SERVER, -1) == Casts.Refusal.NONE;
        }
        return false;
    }
}
