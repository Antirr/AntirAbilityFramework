package me.antir.abilityframework.builtin.ability3.core.action.motion;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.ChangeVelocityType;
import com.hypixel.hytale.server.core.entity.Frozen;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.component.Marker.ThrownMotion;
import me.antir.abilityframework.builtin.ability3.util.Kinematics;
import org.joml.Vector3d;

/**
 * PROTOTYPE — an entity currently in flight from a controlled throw ({@link ThrownMotion}) "techs" out of
 * it, cast by the thrown entity itself (mirrors {@code rt_escape} breaking a grab). Two flavours, both of
 * which cancel the end-of-throw impact damage:
 * <ul>
 *   <li>{@code Mode: "Stop"} — instantly ends the throw: the {@link ThrownMotion} driver state is removed and
 *       the entity unfrozen, so it drops and regains control at once.</li>
 *   <li>{@code Mode: "Slow"} (default) — bleeds the throw off: sets a {@link ThrownMotion#drag} so the driver
 *       decays the velocity over {@code Drag} per second and ends softly once it dips below {@code EndSpeed}.</li>
 * </ul>
 * A no-op if the caster isn't currently being thrown (pair a {@code PlayAnimation} alongside for the little
 * tech animation). Cast it as a one-shot (no lane) so it pierces the Cast×Thrown lane block while airborne.
 *
 * <pre>{ "Type": "CancelThrow", "Mode": "Slow", "Drag": 3.0, "EndSpeed": 2.0 }
 * { "Type": "CancelThrow", "Mode": "Stop" }</pre>
 */
public class CancelThrowAction implements Action
{
    public static final BuilderCodec<CancelThrowAction> CODEC = BuilderCodec.builder(CancelThrowAction.class, CancelThrowAction::new)
        .<String>append(new KeyedCodec<>("Mode", Codec.STRING), (a, v) -> a.mode = v != null ? v : "Slow", a -> a.mode)
        .documentation("\"Slow\" (default, bleed off the throw) or \"Stop\" (end it instantly).").add()
        .append(new KeyedCodec<>("Drag", ScaledFloat.CODEC), (a, v) -> a.drag = v, a -> a.drag)
        .documentation("Slow mode: per-second velocity decay applied by the driver (default 3.0).").add()
        .append(new KeyedCodec<>("EndSpeed", ScaledFloat.CODEC), (a, v) -> a.endSpeed = v, a -> a.endSpeed)
        .documentation("Slow mode: horizontal speed (blocks/s) at or below which the flight ends (default 2.0).").add()
        .build();

    private String mode = "Slow";
    private ScaledFloat drag = ScaledFloat.of(3.0f);
    private ScaledFloat endSpeed = ScaledFloat.of(2.0f);

    public CancelThrowAction() {}

    public CancelThrowAction mode(String mode) { this.mode = mode != null ? mode : "Slow"; return this; }
    public CancelThrowAction drag(float drag) { this.drag = ScaledFloat.of(drag); return this; }
    public CancelThrowAction endSpeed(float endSpeed) { this.endSpeed = ScaledFloat.of(endSpeed); return this; }

    @Override
    public void link(LinkContext ctx)
    {
        drag.resolve(ctx, "Drag");
        endSpeed.resolve(ctx, "EndSpeed");
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        Ref<EntityStore> self = ctx.caster;
        if (self == null || !self.isValid()) return;

        ThrownMotion motion = ctx.commandBuffer.getComponent(self, ThrownMotion.getComponentType());
        if (motion == null) return; // not being thrown — nothing to tech

        // Player throw (client-driven marker): we can't drag a client-simulated velocity, so both modes
        // kill the momentum through the knockback channel (Set 0) — the player stops mid-arc and drops,
        // taking no throw impact. Remove the marker so the tech is one-shot.
        if (motion.clientDriven)
        {
            Kinematics.knockback(ctx, self, new Vector3d(0.0, 0.0, 0.0), ChangeVelocityType.Set);
            ctx.commandBuffer.tryRemoveComponent(self, ThrownMotion.getComponentType());
            return;
        }

        if ("Stop".equalsIgnoreCase(mode))
        {
            // Hand the entity straight back to physics: no damage, it drops from here.
            ctx.commandBuffer.tryRemoveComponent(self, ThrownMotion.getComponentType());
            ctx.commandBuffer.tryRemoveComponent(self, Frozen.getComponentType());
            return;
        }

        // Slow: let the driver bleed it off and land it softly, with no impact damage.
        motion.drag = drag.value(ctx);
        motion.endSpeed = endSpeed.value(ctx);
        motion.impactDamage = 0.0f;
    }
}
