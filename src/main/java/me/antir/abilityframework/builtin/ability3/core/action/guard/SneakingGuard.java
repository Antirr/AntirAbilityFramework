package me.antir.abilityframework.builtin.ability3.core.action.guard;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.protocol.MovementStates;
import com.hypixel.hytale.server.core.entity.movement.MovementStatesComponent;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.FailReason;

/**
 * Guards on the CASTER crouching: {"Type": "Sneaking"} — the posture gate
 * ({"Sneaking": false} inverts, or wrap in Not). Reads the engine's replicated
 * MovementStates (forced crouch — low ceilings — counts). For dispatch STEERING
 * (crouch-variant moves) use {@code "Variants": ["Sneaking"]} instead — dispatch
 * never evaluates guards.
 */
public class SneakingGuard implements Action
{
    public static final BuilderCodec<SneakingGuard> CODEC = BuilderCodec.builder(SneakingGuard.class, SneakingGuard::new)
        .append(new KeyedCodec<>("Sneaking", Codec.BOOLEAN), (c, v) -> c.sneaking = v, c -> c.sneaking)
        .documentation("Pass while crouching (true, default) or only while NOT crouching (false).")
        .add()
        .build();

    private boolean sneaking = true;

    public SneakingGuard() {}

    public SneakingGuard(boolean sneaking) { this.sneaking = sneaking; }

    @Override
    public boolean sideEffectFree() {
        return true;
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        MovementStatesComponent component = ctx.commandBuffer.getComponent(ctx.caster, MovementStatesComponent.getComponentType());
        MovementStates states = component != null ? component.getMovementStates() : null;
        boolean crouching = states != null && (states.crouching || states.forcedCrouching);
        if (crouching != sneaking) ctx.fail(FailReason.GUARD, "Sneaking");
    }
}
