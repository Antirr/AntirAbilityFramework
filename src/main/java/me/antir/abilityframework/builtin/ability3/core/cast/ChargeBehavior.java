package me.antir.abilityframework.builtin.ability3.core.cast;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.core.charge.ChargeObservers;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.core.program.Segment;

/**
 * The HOLD, as a segment kind — everything {@link CastRuntime} used to special-case behind
 * {@code isCharge()}, gathered into the one object that owns it.
 *
 * <p>The maths still lives in {@link ChargeRuntime} (it is shared with the readout feed and the
 * activation doors); what moved here is the LIFECYCLE: start the clock on arm, own the pulse,
 * refuse a release under the authored minimum, commit the deferred cooldown when the hold is good
 * for it, and close the readout on whichever path ends the segment.
 */
public final class ChargeBehavior implements SegmentBehavior
{
    public static final ChargeBehavior INSTANCE = new ChargeBehavior();

    private ChargeBehavior() {}

    /** A hold is watched every tick — its authored interval lowers to 0. */
    @Override
    public boolean pulsesEveryTick() {
        return true;
    }

    @Override
    public void onArm(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                      Ref<EntityStore> owner, Cast cast, Segment segment, long tick) {
        ChargeRuntime.begin(cast, tick);
    }

    /** The hold owns its pulse entirely — the generic channel body never runs for a charge. */
    @Override
    public boolean onPulse(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                           Ref<EntityStore> owner, Cast cast, Segment segment, long tick)
    {
        ChargeRuntime.pulse(store, commandBuffer, owner, cast, segment.charge);
        return false;
    }

    /**
     * The button came up. Released under the authored minimum the hold was never worth anything,
     * so the cast ABORTS rather than firing a stunted version of itself — nothing was committed
     * (the cooldown is still pending, the deferred costs still unspent), so this is simply where
     * the press stops.
     */
    @Override
    public byte onComplete(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                           Ref<EntityStore> owner, Cast cast, Segment segment, long tick)
    {
        if (!ChargeRuntime.meetsMinimum(store, cast, segment.charge)) return ABORT;
        // The hold is good for it: NOW the cooldown arms, at the moment the old code called
        // castMove. A tap that only selected, or an abandoned hold, never reaches this.
        commitPendingCooldown(store, commandBuffer, cast);
        return ADVANCE;
    }

    /** A hold takes its readout with it however it ends — released, interrupted or abandoned. */
    @Override
    public void onEnd(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer,
                      Ref<EntityStore> owner, Cast cast, Segment segment, boolean completed) {
        ChargeObservers.end(store, commandBuffer, cast.caster, cast.pressOrdinal);
    }

    /**
     * Arms the cooldown a charge press deferred past its hold.
     *
     * <p>A charge press must not spend the ability's cooldown just for being HELD: a tap that ends
     * up selecting rather than casting, or a hold released under its minimum, has to leave the slot
     * untouched. So a move with a charge segment arms its cooldown when that segment completes, and
     * every other move still arms it at activation.
     */
    private static void commitPendingCooldown(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, Cast cast)
    {
        if (cast.pendingCooldownTicks < 0 || cast.slot < 0) return;
        String abilityId = cast.program.id;
        AbilityProgram.Move move = cast.move();
        long tick = store.getExternalData().getWorld().getTick();
        int tps = store.getExternalData().getWorld().getTps();
        if (move != null && !move.usesSlotCharges)
            AbilityBooks.consumeMoveCharge(commandBuffer, cast.caster, abilityId, move.index,
                cast.program.moves.length, tick, cast.pendingCooldownTicks, cast.pendingBetweenTicks);
        else if (cast.pendingCooldownTicks > 0)
            AbilityBooks.consumeCharge(commandBuffer, cast.caster, abilityId, tick,
                cast.pendingCooldownTicks, tps, cast.pendingBetweenTicks);
        cast.pendingCooldownTicks = -1;
        cast.pendingBetweenTicks = 0L;
    }
}
