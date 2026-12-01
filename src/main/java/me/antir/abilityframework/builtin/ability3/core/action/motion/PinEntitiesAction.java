package me.antir.abilityframework.builtin.ability3.core.action.motion;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.component.Marker.PullHold;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.core.query.EntityReach;
import me.antir.abilityframework.builtin.ability3.core.query.EntityScan;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import org.joml.Vector3d;

/**
 * PROTOTYPE capture half of the Entity-tool carry ({@code BuilderToolSetEntityTransform} semantics).
 * Each pulse this only CAPTURES: any non-player entity inside {@code Radius} of {@code ctx.self}
 * that is not already marked gets {@code Frozen}, its entry offset snapshotted into {@link PullHold},
 * {@code ctx.self} stamped as its holder, and its UUID registered in the construct's own
 * {@link AbilityData} ref group under {@code Key} (so data verbs — {@code Unpin}, {@code ConsumeRef}
 * — can enumerate the held set). From then on the session is STICKY — {@code PinFollowSystem}
 * drives the captive every tick, independent of this radius, until the holder despawns or an
 * {@code Unpin} releases it:
 * <pre>{"Type": "Pin", "Radius": 4.0, "ReelSpeed": 3.0, "ReelRamp": 6.0,
 *  "HoldRadius": 0.8, "Smoothing": 9.0, "Vary": 0.4}</pre>
 *
 * <p>The drive is not a rigid snap: the captured offset REELS toward the center ({@code ReelSpeed}
 * blocks/s at the rim, gaining {@code ReelRamp} as it closes, settling at {@code HoldRadius}), and
 * the captive's own motion trails the moving target through exponential {@code Smoothing}.
 * {@code Vary} (0..1) randomizes each captive's reel and trail (±that fraction) so a group doesn't
 * move in lockstep. Players are skipped (client-simulated; absolute server writes rubber-band
 * them — the Entity tool refuses them for the same reason), as are other constructs, and entities
 * still inside an {@code Unpin} re-capture immunity window. {@code ResetAnimation:false} leaves the
 * captive's animation untouched (default resets Movement to Idle like the tool, since Frozen halts
 * the role tick but the last clip keeps looping client-side).
 */
public class PinEntitiesAction implements Action
{
    public static final BuilderCodec<PinEntitiesAction> CODEC = BuilderCodec.builder(PinEntitiesAction.class, PinEntitiesAction::new)
        .append(new KeyedCodec<>("Radius", ScaledFloat.CODEC, true), (a, v) -> a.radius = v, a -> a.radius)
        .documentation("Capture range around ctx.self; anything entering it is pinned at its entry offset (the grab is sticky afterwards).").add()
        .append(new KeyedCodec<>("ReelSpeed", ScaledFloat.CODEC), (a, v) -> a.reelSpeed = v, a -> a.reelSpeed)
        .documentation("Blocks/s the captured offset shrinks toward the center at the capture edge (0 = hold at entry offset).").add()
        .append(new KeyedCodec<>("ReelRamp", ScaledFloat.CODEC), (a, v) -> a.reelRamp = v, a -> a.reelRamp)
        .documentation("Extra blocks/s gained linearly as the captive closes on the center (faster the closer it gets).").add()
        .append(new KeyedCodec<>("HoldRadius", ScaledFloat.CODEC), (a, v) -> a.holdRadius = v, a -> a.holdRadius)
        .documentation("Offset length the reel settles at (0 = dead center).").add()
        .append(new KeyedCodec<>("Smoothing", ScaledFloat.CODEC), (a, v) -> a.smoothing = v, a -> a.smoothing)
        .documentation("Exponential trailing rate for the captive's motion — it glides a beat behind the holder; higher = tighter. 0 = hard snap.").add()
        .append(new KeyedCodec<>("Vary", ScaledFloat.CODEC), (a, v) -> a.vary = v, a -> a.vary)
        .documentation("0..1: per-captive random variance (±fraction) on ReelSpeed and Smoothing so a group moves organically, not in lockstep.").add()
        .append(new KeyedCodec<>("ResetAnimation", Codec.BOOLEAN), (a, v) -> a.resetAnimation = v == null || v, a -> a.resetAnimation)
        .documentation("Default true: reset the captive's Movement animation to Idle on capture (and clear it on release). False = leave animations alone.").add()
        .append(new KeyedCodec<>("Key", Codec.STRING), (a, v) -> a.key = v != null ? v : "Pinned", a -> a.key)
        .documentation("AbilityData ref-group slot ON THE CONSTRUCT that tracks the held entities (read back by Unpin/ConsumeRef).").add()
        .append(new KeyedCodec<>("Scope", EntityScan.Scope.CODEC), (a, v) -> a.scope = v, a -> a.scope)
        .documentation("Spatial set to capture: Tangible (players+mobs, default), Items, or All.").add()
        .build();

    private ScaledFloat radius = ScaledFloat.of(4.0f);
    private ScaledFloat reelSpeed = ScaledFloat.of(3.0f);
    private ScaledFloat reelRamp = ScaledFloat.of(6.0f);
    private ScaledFloat holdRadius = ScaledFloat.of(0.8f);
    private ScaledFloat smoothing = ScaledFloat.of(9.0f);
    private ScaledFloat vary = ScaledFloat.of(0.35f);
    private boolean resetAnimation = true;
    private String key = "Pinned";
    private transient int keyIndex;
    private EntityScan.Scope scope = EntityScan.Scope.Tangible;

    @Override
    public void link(LinkContext ctx)
    {
        radius.resolve(ctx, "Radius");
        radius.validateRange(ctx, "Radius", 0.1f, 64.0f);
        reelSpeed.resolve(ctx, "ReelSpeed");
        reelRamp.resolve(ctx, "ReelRamp");
        holdRadius.resolve(ctx, "HoldRadius");
        smoothing.resolve(ctx, "Smoothing");
        vary.resolve(ctx, "Vary");
        vary.validateRange(ctx, "Vary", 0.0f, 1.0f);
        keyIndex = DataKeys.intern(key);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.store == null) return;
        TransformComponent transform = ctx.commandBuffer.getComponent(ctx.self, TransformComponent.getComponentType());
        if (transform == null) return;
        Vector3d center = new Vector3d(transform.getPosition());
        double range = ctx.scaled(radius);

        EntityScan.nearby(ctx.commandBuffer, center, range, scope,
            target -> capture(ctx, center, target),
            target -> !AbilityContext.sameEntity(target, ctx.self)
                && !AbilityContext.sameEntity(target, ctx.caster)
                && EntityReach.allows(ctx, target));
    }

    private void capture(AbilityContext ctx, Vector3d center, Ref<EntityStore> target)
    {
        // Entity-tool parity: never players (client-simulated; absolute writes rubber-band them),
        // never sibling constructs (their own behaviors drive their transforms).
        if (ctx.store.getComponent(target, PlayerRef.getComponentType()) != null) return;
        if (ctx.store.getComponent(target, Construct.getComponentType()) != null) return;

        // A lingering marker is either a live session or an Unpin re-capture immunity window.
        if (ctx.store.getComponent(target, PullHold.getComponentType()) != null) return;

        TransformComponent tf = ctx.store.getComponent(target, TransformComponent.getComponentType());
        if (tf == null) return;

        // Session start: freeze, snapshot the entry offset, stamp the holder — the tool's select.
        Vector3d p = tf.getPosition();
        Vector3d offset = new Vector3d(p.x - center.x, p.y - center.y, p.z - center.z);
        PinOps.capture(ctx, target, ctx.self, offset, offset.length(),
            ctx.scaled(reelSpeed), ctx.scaled(reelRamp), ctx.scaled(holdRadius),
            ctx.scaled(smoothing), ctx.scaled(vary), !resetAnimation, false);

        // Register the captive in the construct's held set — the data-verb-visible roster.
        UUIDComponent uuid = ctx.commandBuffer.getComponent(target, UUIDComponent.getComponentType());
        if (uuid != null)
        {
            AbilityData selfData = ctx.ensureComponent(ctx.self, AbilityData.getComponentType());
            selfData.addRef(keyIndex, uuid.getUuid(), 0L);
        }
    }
}
