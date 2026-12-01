package me.antir.abilityframework.builtin.ability3.core.action.motion;
import me.antir.abilityframework.builtin.ability3.core.action.Action;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.physics.component.Velocity;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.program.ProgramBuilder;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.util.Kinematics;
import org.joml.Vector3d;

/**
 * The framework-native port of the engine's {@code MovementCondition} interaction: runs
 * ONE branch chosen by the caster's movement input relative to their facing — the
 * 8-way dodge dispatch (Daggers_Bash's directional dashes). The engine branches on the
 * client-synced MovementDirection, which only exists inside interaction chains; here the
 * direction is derived from the client-reported movement velocity
 * ({@code Velocity.getClientVelocity()}, written by PlayerInput every movement update)
 * bucketed into 45° sectors around the head yaw.
 *
 * <p>Standing still runs {@code Idle} (falling back to {@code Forward} when absent —
 * the native dispatcher's {@code Failed: Forward} behavior). A chosen branch with no
 * actions also falls back to {@code Forward}.
 *
 * <pre>{ "Type": "MovementSwitch",
 *   "Forward": [...], "Back": [...], "Left": [...], "Right": [...],
 *   "ForwardLeft": [...], "ForwardRight": [...], "BackLeft": [...], "BackRight": [...] }</pre>
 */
public class MovementSwitchAction implements Action
{
    /** Below this squared horizontal speed the caster counts as idle. Client velocity
     *  units differ by transport (~0.15 blocks/tick walking); 0.05 blocks catches both. */
    private static final double IDLE_SQ = 0.05 * 0.05;

    public static final BuilderCodec<MovementSwitchAction> CODEC = BuilderCodec.builder(MovementSwitchAction.class, MovementSwitchAction::new)
        .append(new KeyedCodec<>("Forward", ActionList.CODEC), (a, v) -> a.forward = v != null ? v : ActionList.EMPTY, a -> a.forward).add()
        .append(new KeyedCodec<>("Back", ActionList.CODEC), (a, v) -> a.back = v != null ? v : ActionList.EMPTY, a -> a.back).add()
        .append(new KeyedCodec<>("Left", ActionList.CODEC), (a, v) -> a.left = v != null ? v : ActionList.EMPTY, a -> a.left).add()
        .append(new KeyedCodec<>("Right", ActionList.CODEC), (a, v) -> a.right = v != null ? v : ActionList.EMPTY, a -> a.right).add()
        .append(new KeyedCodec<>("ForwardLeft", ActionList.CODEC), (a, v) -> a.forwardLeft = v != null ? v : ActionList.EMPTY, a -> a.forwardLeft).add()
        .append(new KeyedCodec<>("ForwardRight", ActionList.CODEC), (a, v) -> a.forwardRight = v != null ? v : ActionList.EMPTY, a -> a.forwardRight).add()
        .append(new KeyedCodec<>("BackLeft", ActionList.CODEC), (a, v) -> a.backLeft = v != null ? v : ActionList.EMPTY, a -> a.backLeft).add()
        .append(new KeyedCodec<>("BackRight", ActionList.CODEC), (a, v) -> a.backRight = v != null ? v : ActionList.EMPTY, a -> a.backRight).add()
        .append(new KeyedCodec<>("Idle", ActionList.CODEC), (a, v) -> a.idle = v != null ? v : ActionList.EMPTY, a -> a.idle)
        .documentation("Runs when the caster is not moving; absent = the Forward branch (native Failed behavior).").add()
        .build();

    private ActionList forward = ActionList.EMPTY;
    private ActionList back = ActionList.EMPTY;
    private ActionList left = ActionList.EMPTY;
    private ActionList right = ActionList.EMPTY;
    private ActionList forwardLeft = ActionList.EMPTY;
    private ActionList forwardRight = ActionList.EMPTY;
    private ActionList backLeft = ActionList.EMPTY;
    private ActionList backRight = ActionList.EMPTY;
    private ActionList idle = ActionList.EMPTY;

    @Override
    public void link(LinkContext ctx)
    {
        forward.link(ctx, "Forward");
        back.link(ctx, "Back");
        left.link(ctx, "Left");
        right.link(ctx, "Right");
        forwardLeft.link(ctx, "ForwardLeft");
        forwardRight.link(ctx, "ForwardRight");
        backLeft.link(ctx, "BackLeft");
        backRight.link(ctx, "BackRight");
        idle.link(ctx, "Idle");
    }

    @Override
    public void compileChildren(ProgramBuilder builder)
    {
        forward.compile(builder);
        back.compile(builder);
        left.compile(builder);
        right.compile(builder);
        forwardLeft.compile(builder);
        forwardRight.compile(builder);
        backLeft.compile(builder);
        backRight.compile(builder);
        idle.compile(builder);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        pick(ctx).run(ctx);
    }

    private ActionList pick(AbilityContext ctx)
    {
        if (ctx.caster == null || !ctx.caster.isValid()) return fallback(idle);
        Velocity vel = ctx.store.getComponent(ctx.caster, Velocity.getComponentType());
        HeadRotation head = ctx.store.getComponent(ctx.caster, HeadRotation.getComponentType());
        if (vel == null || head == null) return fallback(idle);

        Vector3d motion = new Vector3d(vel.getClientVelocity());
        motion.y = 0.0;
        if (motion.lengthSquared() < IDLE_SQ) return fallback(idle);

        Vector3d look = new Vector3d(head.getDirection());
        look.y = 0.0;
        // Looking straight up/down leaves no yaw to bucket against — treat as forward.
        if (look.lengthSquared() < 1.0e-6) return fallback(forward);
        look.normalize();
        Kinematics.LevelBasis basis = Kinematics.LevelBasis.of(look);

        double lf = motion.x * look.x + motion.z * look.z;
        double lr = motion.x * basis.rightX() + motion.z * basis.rightZ();
        double angle = Math.toDegrees(Math.atan2(lr, lf));
        double abs = Math.abs(angle);

        ActionList chosen;
        if (abs <= 22.5) chosen = forward;
        else if (abs <= 67.5) chosen = angle > 0 ? forwardRight : forwardLeft;
        else if (abs <= 112.5) chosen = angle > 0 ? right : left;
        else if (abs <= 157.5) chosen = angle > 0 ? backRight : backLeft;
        else chosen = back;
        return fallback(chosen);
    }

    /** Native fallback semantics: an unauthored/empty branch runs Forward instead. */
    private ActionList fallback(ActionList chosen)
    {
        return chosen.isEmpty() ? forward : chosen;
    }
}
