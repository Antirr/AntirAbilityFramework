package me.antir.abilityframework.builtin.ability3.core.action.motion;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.entity.Frozen;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.component.Marker.GrippedEntity;

/**
 * PROTOTYPE — records the first gathered target as the caster's single held entity ({@link GrippedEntity})
 * and (for a normal grab) freezes it. Rolls a random side (left/right) that the hold offset and the throw
 * launch side both read, so the grabbed entity sits — and later launches — from that shoulder. Run inside
 * the grab's ForEachTarget. The throw/release then act on this stored reference directly, never a radius search.
 *
 * <p>{@code Cling:true} marks the alternative "grab-onto" grab: the victim is NOT frozen (it roams freely and
 * drags the grabber along via {@link ClingToTargetAction}). The flag is stored on the grip so the throw/release
 * know not to launch/unfreeze a cling victim.
 *
 * <pre>{ "Type": "Grip" }               // normal grab: freeze + hold the victim
 * { "Type": "Grip", "Cling": true }   // grab-onto: leave the victim free, cling to it</pre>
 */
public class GripAction implements Action
{
    public static final BuilderCodec<GripAction> CODEC = BuilderCodec.builder(GripAction.class, GripAction::new)
        .<Boolean>append(new KeyedCodec<>("Cling", Codec.BOOLEAN), (a, v) -> a.cling = v != null && v, a -> a.cling)
        .documentation("true = grab-onto (victim stays free, grabber is dragged along; not frozen). Default false.").add()
        .build();

    private boolean cling = false;

    public GripAction() {}

    public GripAction cling(boolean cling) { this.cling = cling; return this; }

    @Override
    public void link(LinkContext ctx) {}

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.caster == null || !ctx.caster.isValid() || ctx.targetCount <= 0) return;
        Ref<EntityStore> victim = ctx.targets[0];
        if (victim == null || !victim.isValid()) return;

        GrippedEntity grip = ctx.ensureComponent(ctx.caster, GrippedEntity.getComponentType());
        grip.entity = victim;
        grip.side = ctx.rng.nextInt(2) == 0 ? -1 : 1;
        grip.cling = cling;
        grip.thrown = false;

        // Normal grab freezes the victim so HoldInFront can hold it dead still; the cling grab leaves it
        // free (the grabber is the one moved), so don't freeze in that case. Never freeze a player — Frozen
        // only gates NPC role ticks and a player is carried via the client-sim knockback spring instead.
        boolean victimIsPlayer = ctx.store.getComponent(victim, PlayerRef.getComponentType()) != null;
        if (!cling && !victimIsPlayer) ctx.commandBuffer.ensureComponent(victim, Frozen.getComponentType());
    }
}
