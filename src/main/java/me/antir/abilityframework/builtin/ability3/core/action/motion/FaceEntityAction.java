package me.antir.abilityframework.builtin.ability3.core.action.motion;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.Anchor;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import org.joml.Vector3d;

/**
 * Rotates one entity's BODY to face another, leaving the head free — the "grabbed entities always face
 * each other" polish for the telekinesis grabs. Body rotation lives on {@link TransformComponent} and the
 * look/head aim on {@link HeadRotation}; this action only touches the body yaw (via {@code TransformComponent})
 * so the victim/grabber turns to square up while its head keeps aiming wherever it likes.
 *
 * <p>Intended for the {@code OnTick} of a grab channel:
 * <ul>
 *   <li>normal grab — {@code Source: Self, Toward: Caster} so the held victim faces the grabber;</li>
 *   <li>grab-onto — {@code Source: Caster, Toward: Self} so the clinging grabber squares up to the victim.</li>
 * </ul>
 * Works cleanly on a Frozen victim (nothing overwrites its transform); on a player it is best-effort
 * (the client owns body yaw).
 *
 * <pre>{ "Type": "Face", "Source": "Self", "Toward": "Caster" }          // yaw only, head untouched
 * { "Type": "Face", "Source": "Caster", "Toward": "Self", "Pitch": true }</pre>
 */
public class FaceEntityAction implements Action
{
    public static final BuilderCodec<FaceEntityAction> CODEC = BuilderCodec.builder(FaceEntityAction.class, FaceEntityAction::new)
        .append(new KeyedCodec<>("Source", Anchor.CODEC), (a, v) -> a.source = v != null ? v : Anchor.Self, a -> a.source)
        .documentation("Whose body to rotate: Self (default, the victim), Caster, or Targets.").add()
        .append(new KeyedCodec<>("Toward", Anchor.CODEC), (a, v) -> a.toward = v != null ? v : Anchor.Caster, a -> a.toward)
        .documentation("Who to face: Caster (default), Self, or Targets[0].").add()
        .<Boolean>append(new KeyedCodec<>("Pitch", Codec.BOOLEAN), (a, v) -> a.pitch = v != null && v, a -> a.pitch)
        .documentation("Also tilt the body up/down toward the target (default false = yaw only).").add()
        .<Boolean>append(new KeyedCodec<>("Head", Codec.BOOLEAN), (a, v) -> a.head = v != null && v, a -> a.head)
        .documentation("Also turn the head (default false = body only, the intended behaviour).").add()
        .build();

    private Anchor source = Anchor.Self;
    private Anchor toward = Anchor.Caster;
    private boolean pitch = false;
    private boolean head = false;

    public FaceEntityAction() {}

    public FaceEntityAction source(Anchor source) { this.source = source != null ? source : Anchor.Self; return this; }
    public FaceEntityAction toward(Anchor toward) { this.toward = toward != null ? toward : Anchor.Caster; return this; }
    public FaceEntityAction pitch(boolean pitch) { this.pitch = pitch; return this; }
    public FaceEntityAction head(boolean head) { this.head = head; return this; }

    @Override
    public void link(LinkContext ctx) {}

    @Override
    public void execute(AbilityContext ctx)
    {
        Ref<EntityStore> src = resolve(ctx, source);
        Ref<EntityStore> tgt = resolve(ctx, toward);
        if (src == null || !src.isValid() || tgt == null || !tgt.isValid() || AbilityContext.sameEntity(src, tgt)) return;

        // Read + mutate transforms via the shared store (this may run inside RunnerTickSystem's forked
        // buffer, where staging another entity's live-component write races the physics tick).
        TransformComponent srcTransform = ctx.store.getComponent(src, TransformComponent.getComponentType());
        TransformComponent tgtTransform = ctx.store.getComponent(tgt, TransformComponent.getComponentType());
        if (srcTransform == null || tgtTransform == null) return;

        Vector3d dir = new Vector3d(tgtTransform.getPosition()).sub(srcTransform.getPosition());
        double horiz = dir.x * dir.x + dir.z * dir.z;
        if (horiz < 1.0e-8) return; // stacked vertically — no meaningful yaw

        float yaw = (float) Math.atan2(-dir.x, -dir.z);
        Rotation3f body = srcTransform.getRotation();
        body.setYaw(yaw);
        if (pitch)
        {
            double len = Math.sqrt(horiz + dir.y * dir.y);
            body.setPitch((float) Math.asin(-dir.y / len));
        }

        if (head)
        {
            HeadRotation headRot = ctx.store.getComponent(src, HeadRotation.getComponentType());
            if (headRot != null) headRot.getRotation().setYaw(yaw);
        }
    }

    private static Ref<EntityStore> resolve(AbilityContext ctx, Anchor anchor)
    {
        return switch (anchor)
        {
            case Caster -> ctx.caster;
            case Self -> ctx.self;
            case Targets -> ctx.targetCount > 0 ? ctx.targets[0] : null;
        };
    }
}
