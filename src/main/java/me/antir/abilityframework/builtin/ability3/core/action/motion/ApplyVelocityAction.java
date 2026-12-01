package me.antir.abilityframework.builtin.ability3.core.action.motion;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.core.action.Anchor;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.ChangeVelocityType;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.physics.component.Velocity;
import com.hypixel.hytale.server.core.modules.splitvelocity.VelocityConfig;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloatArray;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.util.Kinematics;
import org.joml.Vector3d;

/**
 * Launches the anchor entity with a look-relative velocity — the scripted movement
 * primitive behind sword-skill choreography (a dash into the slash, a leap along the aim).
 * The basis comes from the anchor's own look: {@code Forward} along it, {@code Right}
 * perpendicular on the level plane, {@code Up} straight up — so "slash while drifting
 * diagonally left" is {@code Forward + negative Right}.
 *
 * <p>{@code Space}:
 * <ul>
 *   <li>{@code Horizontal} (default) — Forward follows the yaw only (level dash even
 *       while looking down at the target);</li>
 *   <li>{@code Look} — Forward follows the full 3D look, so aiming up leaps up (Sonic
 *       Leap's up-to-90° launch).</li>
 * </ul>
 *
 * <p>{@code Mode} {@code Set} (default) replaces the current velocity — choreography wants
 * deterministic hops; {@code Add} stacks onto it.
 *
 * <p>The launch is routed by entity kind: a <b>player</b> target rides the engine knockback
 * component (client-simulated movement, so the server injects velocity), while a
 * <b>non-player</b> target is driven through its physics {@link Velocity} component so the
 * launch integrates through the engine's own server-side movement instead of being contested
 * by it (this is why a telekinetic throw of a mob only lands where you aim via this path).
 *
 * <p>{@code FromCaster} (default false) takes the look basis from {@code ctx.caster} rather
 * than the launched entity's own head — a grabber throwing a victim along the grabber's aim.
 *
 * <pre>{ "Type": "ApplyVelocity", "Forward": 0.6, "Up": 0.1 }
 * { "Type": "ApplyVelocity", "Forward": 1.4, "Space": "Look" }   // Sonic Leap
 * { "Type": "ApplyVelocity", "Forward": 14, "Up": 3, "Space": "Look", "FromCaster": true,
 *   "Target": "Targets" }                                        // telekinetic throw</pre>
 */
public class ApplyVelocityAction implements Action
{
    public enum Space
    {
        Horizontal,
        Look,
        Toward,
        /**
         * Forward runs along the horizontal TANGENT of the first query target — perpendicular to
         * the line to it, so a positive Forward circles one way and a negative Forward the other.
         * Pair it with a {@code Toward} launch on the same tick for a pendulum: tangent carries
         * the arc, {@code Toward} is the rope holding the radius.
         */
        Tangent,
        /**
         * Forward follows a direction some EARLIER action published into {@link AbilityData}, named by
         * {@code "Key"}: the action reads {@code <Key>X}, {@code <Key>Y} and {@code <Key>Z} off the
         * caster and normalizes them. Deliberately knows nothing about who wrote them or why — a wall
         * probe, a homing solver and a scripted cutscene can all feed the same launch.
         *
         * <p>This is what lets a directional launch stay ONE action. Without it every new source of a
         * direction needs its own launch verb re-implementing channels, configs, air scaling and the
         * knockback fallback.
         *
         * <p>Nothing published, or a zero vector = no launch. A missing direction must never silently
         * become "forward".
         */
        Data,
        /**
         * Forward follows the entity's CURRENT horizontal motion — for players the
         * client-reported movement velocity (PlayerInput → Velocity.setClient), i.e. the
         * WASD direction actually being run. Standing still falls back to Horizontal
         * (yaw-forward). This is the dodge-roll basis: strafe left + dash = dash left,
         * like the native MovementCondition-dispatched Dodge/daggers dashes.
         */
        Motion;

        public static final EnumCodec<Space> CODEC = new EnumCodec<>(Space.class);
    }

    public enum Mode
    {
        Set,
        Add;

        public static final EnumCodec<Mode> CODEC = new EnumCodec<>(Mode.class);
    }

    /** Which velocity channel to inject on. */
    public enum Channel
    {
        /** Engine knockback (ApplyPlayerKnockback / ApplyKnockback) — gravity-affected arc, good for throws. */
        Knockback,
        /** Physics Velocity component — the same smooth channel the Blue orb pull uses; direct, gravity-light. */
        Velocity;

        public static final EnumCodec<Channel> CODEC = new EnumCodec<>(Channel.class);
    }

    public static final BuilderCodec<ApplyVelocityAction> CODEC = BuilderCodec.builder(ApplyVelocityAction.class, ApplyVelocityAction::new)
        .append(new KeyedCodec<>("Forward", ScaledFloat.CODEC), (a, v) -> a.forward = v, a -> a.forward)
        .documentation("Velocity along the look (blocks/tick-ish knockback units; negative = backward).").add()
        .append(new KeyedCodec<>("Right", ScaledFloat.CODEC), (a, v) -> a.right = v, a -> a.right)
        .documentation("Sideways velocity on the level plane (negative = left).").add()
        .append(new KeyedCodec<>("Up", ScaledFloat.CODEC), (a, v) -> a.up = v, a -> a.up)
        .documentation("Straight-up velocity (negative = down).").add()
        .append(new KeyedCodec<>("Space", Space.CODEC), (a, v) -> a.space = v != null ? v : Space.Horizontal, a -> a.space)
        .documentation("Forward basis: Horizontal (yaw only, default), Look (full 3D aim), Toward (aim from the launched entity at the first query target — a slingshot toward it), Tangent (perpendicular to the first query target, for swinging), or Motion (the entity's current horizontal movement direction — WASD-directional dodge; falls back to yaw-forward when idle).").add()
        .append(new KeyedCodec<>("Mode", Mode.CODEC), (a, v) -> a.mode = v != null ? v : Mode.Set, a -> a.mode)
        .documentation("Set (default) replaces the current velocity; Add stacks onto it.").add()
        .append(new KeyedCodec<>("Channel", Channel.CODEC), (a, v) -> a.channel = v != null ? v : Channel.Knockback, a -> a.channel)
        .documentation("Knockback (default, gravity arc) or Velocity (the Blue orb's smooth physics channel, for all entity kinds).").add()
        .append(new KeyedCodec<>("Target", Anchor.CODEC), (a, v) -> a.target = v != null ? v : Anchor.Caster, a -> a.target).add()
        .<Boolean>append(new KeyedCodec<>("FromCaster", com.hypixel.hytale.codec.Codec.BOOLEAN), (a, v) -> a.fromCaster = v != null && v, a -> a.fromCaster)
        .documentation("Take the look basis from the caster (throw along the grabber's aim) instead of the launched entity's own head.").add()
        .append(new KeyedCodec<>("NpcScale", ScaledFloat.CODEC), (a, v) -> a.npcScale = v, a -> a.npcScale)
        .documentation("Extra multiplier applied when the LAUNCHED entity is NOT a player (default 1). Author player-sized values; NPCs need far more shove for the same felt knockback, scaled here.").add()
        .<Boolean>append(new KeyedCodec<>("CancelMomentum", com.hypixel.hytale.codec.Codec.BOOLEAN), (a, v) -> a.cancelMomentum = v != null && v, a -> a.cancelMomentum)
        .documentation("Velocity channel only: zero the entity's CORE velocity (a null-config Set — the "
            + "knockback path) in the same tick BEFORE applying this launch. A Config'd velocity rides the "
            + "client's split-velocity overlay, which core physics (accumulated gravity, run-up) adds to — "
            + "without this, a second airborne dash is swallowed or deflected by the built-up fall. "
            + "True = every dash starts from rest, any direction, repeatably (the old Blink dash's "
            + "'ignores run-up' property).").add()
        .append(new KeyedCodec<>("VerticalClamp", ScaledFloatArray.CODEC), (a, v) -> a.verticalClamp = v, a -> a.verticalClamp)
        .documentation("[minDeg, maxDeg] — Space Look only: clamp the look pitch used for the launch "
            + "direction, the native ApplyForce VerticalClamp (the daggers forward dash uses [0, 90]: "
            + "follows the aim upward but never dives when looking down).").add()
        .append(new KeyedCodec<>("Key", com.hypixel.hytale.codec.Codec.STRING), (a, v) -> a.dataKey = v != null ? v : "", a -> a.dataKey)
        .documentation("Space Data only: base name of the AbilityData keys holding the direction — \"Wall.Normal\" "
            + "reads Wall.NormalX/Y/Z off the caster. Whatever published them decides what the direction means.").add()
        .append(new KeyedCodec<>("AirScale", ScaledFloat.CODEC), (a, v) -> a.airScale = v, a -> a.airScale)
        .documentation("Multiplier applied to the WHOLE launch when the receiving entity is airborne. "
            + "Defaults to 0.6: a shove landing on someone with no ground under them should carry less, and "
            + "that is the right default for the launchers, throws and knockbacks that make up most content. "
            + "DASH abilities override it to 1 — an air dash is the whole point of the ability, not a "
            + "degraded version of a ground one. Uniform on purpose: scaling only the horizontal plane "
            + "would tilt a pitched launch upward and send it somewhere other than aimed.").add()
        .append(new KeyedCodec<>("Config", VelocityConfig.CODEC), (a, v) -> a.config = v, a -> a.config)
        .documentation("Engine VelocityConfig (Air/GroundResistance[Max], Threshold, Style) attached to the "
            + "velocity instruction — Velocity channel only. This is the native ApplyForce dash mechanism: "
            + "for a player the config rides the ChangeVelocity packet and the CLIENT simulates the slide "
            + "with these resistances (the bow dash feel), instead of raw default physics eating the "
            + "horizontal component. Omit for the old bare-instruction behavior.").add()
        .build();

    private ScaledFloat forward = ScaledFloat.of(0.0f);
    private ScaledFloat right = ScaledFloat.of(0.0f);
    private ScaledFloat up = ScaledFloat.of(0.0f);
    private Space space = Space.Horizontal;
    private Mode mode = Mode.Set;
    private Channel channel = Channel.Knockback;
    private Anchor target = Anchor.Caster;
    private boolean fromCaster;
    private ScaledFloat npcScale = ScaledFloat.of(1.0f);
    private ScaledFloat airScale = ScaledFloat.of(0.6f);
    private String dataKey = "";
    /** Interned at link — the tag index is not up while classes load for registration. */
    private transient int dataKeyX;
    private transient int dataKeyY;
    private transient int dataKeyZ;
    private VelocityConfig config;
    private boolean cancelMomentum;
    private ScaledFloatArray verticalClamp;

    public ApplyVelocityAction() {}

    // ---- code-authoring fluent setters ----------
    public ApplyVelocityAction forward(float forward) { this.forward = ScaledFloat.of(forward); return this; }
    public ApplyVelocityAction right(float right) { this.right = ScaledFloat.of(right); return this; }
    public ApplyVelocityAction up(float up) { this.up = ScaledFloat.of(up); return this; }
    public ApplyVelocityAction space(Space space) { this.space = space != null ? space : Space.Horizontal; return this; }
    public ApplyVelocityAction mode(Mode mode) { this.mode = mode != null ? mode : Mode.Set; return this; }
    public ApplyVelocityAction target(Anchor target) { this.target = target != null ? target : Anchor.Caster; return this; }
    public ApplyVelocityAction fromCaster(boolean fromCaster) { this.fromCaster = fromCaster; return this; }

    @Override
    public void link(LinkContext ctx)
    {
        forward.resolve(ctx, "Forward");
        right.resolve(ctx, "Right");
        up.resolve(ctx, "Up");
        npcScale.resolve(ctx, "NpcScale");
        airScale.resolve(ctx, "AirScale");
        if (space == Space.Data)
        {
            if (dataKey.isEmpty()) ctx.error("ApplyVelocity Space Data needs a \"Key\" naming the published direction");
            else
            {
                dataKeyX = DataKeys.intern(dataKey + "X");
                dataKeyY = DataKeys.intern(dataKey + "Y");
                dataKeyZ = DataKeys.intern(dataKey + "Z");
            }
        }
        if (verticalClamp != null)
        {
            verticalClamp.resolve(ctx, "VerticalClamp", true);
            if (verticalClamp.length() != 2) ctx.error("VerticalClamp must be [minDeg, maxDeg]");
        }
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        switch (target)
        {
            case Caster -> launch(ctx, ctx.caster);
            case Self -> launch(ctx, ctx.self);
            case Targets ->
            {
                for (int i = 0; i < ctx.targetCount; i++)
                    launch(ctx, ctx.targets[i]);
            }
        }
    }

    private void launch(AbilityContext ctx, Ref<EntityStore> entity)
    {
        if (entity == null || !entity.isValid()) return;

        Vector3d look;
        if (space == Space.Data)
        {
            // Read off the CASTER, who is whoever ran the action that published it, even when the
            // launch is aimed at someone else.
            Ref<EntityStore> subject = ctx.caster != null && ctx.caster.isValid() ? ctx.caster : entity;
            AbilityData published = ctx.store.getComponent(subject, AbilityData.getComponentType());
            if (published == null) return;
            look = new Vector3d(
                published.getNumber(dataKeyX, 0.0),
                published.getNumber(dataKeyY, 0.0),
                published.getNumber(dataKeyZ, 0.0));
            // No direction published: the probe never ran, or ran and found nothing. Defaulting to
            // forward here would launch off a wall that isn't there.
            if (look.lengthSquared() < 1.0e-9) return;
            look.normalize();
        }
        else if (space == Space.Tangent)
        {
            // Perpendicular to the line to the target, on the level plane: the arc of a swing.
            // Sign of Forward picks the direction around, so one authored action serves both.
            Ref<EntityStore> aim = ctx.targetCount > 0 ? ctx.targets[0] : null;
            if (aim == null || !aim.isValid()) return;
            TransformComponent from = ctx.store.getComponent(entity, TransformComponent.getComponentType());
            TransformComponent to = ctx.store.getComponent(aim, TransformComponent.getComponentType());
            if (from == null || to == null) return;
            double toX = to.getPosition().x - from.getPosition().x;
            double toZ = to.getPosition().z - from.getPosition().z;
            double flat = Math.sqrt(toX * toX + toZ * toZ);
            // Directly under (or on top of) the anchor there is no tangent to speak of — the arc
            // is degenerate and any direction would be an arbitrary lurch.
            if (flat < 1.0e-3) return;
            look = new Vector3d(toZ / flat, 0.0, -toX / flat);
        }
        else if (space == Space.Toward)
        {
            // Slingshot: aim from the launched entity straight at the first query target (the orb the
            // caster was being pulled toward). No target queued = nothing to aim at, so don't launch.
            Ref<EntityStore> aim = ctx.targetCount > 0 ? ctx.targets[0] : null;
            if (aim == null || !aim.isValid()) return;
            TransformComponent from = ctx.store.getComponent(entity, TransformComponent.getComponentType());
            TransformComponent to = ctx.store.getComponent(aim, TransformComponent.getComponentType());
            if (from == null || to == null) return;
            look = new Vector3d(to.getPosition()).sub(from.getPosition());
            if (look.lengthSquared() < 1.0e-6) return;
            look.normalize();
        }
        else
        {
            look = null;
            if (space == Space.Motion)
            {
                // Motion basis: the entity's current horizontal movement. For players
                // clientVelocity is the client-reported movement vector (PlayerInput),
                // i.e. the WASD direction actually held; the plain velocity covers
                // server-simulated entities. Below ~0.5 blocks/s counts as idle and
                // falls through to the yaw-forward look basis.
                Velocity motion = ctx.store != null ? ctx.store.getComponent(entity, Velocity.getComponentType()) : null;
                if (motion != null)
                {
                    Vector3d dir = new Vector3d(motion.getClientVelocity());
                    dir.y = 0.0;
                    if (dir.lengthSquared() < 0.25)
                    {
                        dir.set(motion.getVelocity());
                        dir.y = 0.0;
                    }
                    if (dir.lengthSquared() >= 0.25) look = dir.normalize();
                }
            }
            if (look == null)
            {
                // Look basis: the launched entity's own head, or the caster's (throw along the aim).
                Ref<EntityStore> basis = fromCaster && ctx.caster != null && ctx.caster.isValid() ? ctx.caster : entity;
                HeadRotation head = ctx.store.getComponent(basis, HeadRotation.getComponentType());
                if (head == null) return;

                look = new Vector3d(head.getDirection());
                if (space != Space.Look) look.y = 0.0;
                if (look.lengthSquared() < 1.0e-6) look.set(0.0, 0.0, 1.0);
                look.normalize();

                // Native ApplyForce VerticalClamp: bound the look pitch of the launch
                // direction (e.g. [0, 90] follows the aim up but never dives). Skipped
                // when aiming near straight up/down — no yaw to rebuild from.
                if (space == Space.Look && verticalClamp != null)
                {
                    double horiz = Math.sqrt(look.x * look.x + look.z * look.z);
                    if (horiz > 1.0e-4)
                    {
                        double pitch = Math.atan2(look.y, horiz);
                        double min = Math.toRadians(verticalClamp.value(ctx, 0));
                        double max = Math.toRadians(verticalClamp.value(ctx, 1));
                        double clamped = Math.max(min, Math.min(max, pitch));
                        if (clamped != pitch)
                        {
                            double scale = Math.cos(clamped) / horiz;
                            look.set(look.x * scale, Math.sin(clamped), look.z * scale);
                        }
                    }
                }
            }
        }

        // Level-plane right-hand vector of the look (up × forward).
        Kinematics.LevelBasis basis = Kinematics.LevelBasis.of(look);

        float fwd = ctx.scaled(forward);
        float side = ctx.scaled(right);
        float lift = ctx.scaled(up);
        // Authored values are player-sized; NPCs need far more shove for the same felt knockback.
        float scale = ctx.scaled(npcScale);
        if (scale != 1.0f && ctx.store.getComponent(entity,
                com.hypixel.hytale.server.core.universe.PlayerRef.getComponentType()) == null)
        {
            fwd *= scale;
            side *= scale;
            lift *= scale;
        }

        Vector3d velocity = new Vector3d(
            look.x * fwd + basis.rightX() * side,
            look.y * fwd + lift,
            look.z * fwd + basis.rightZ() * side);
        // Optional air nerf, uniform so the aim survives it (see Kinematics.applyAirScale).
        Kinematics.applyAirScale(ctx.store, entity, velocity, ctx.scaled(airScale));
        ChangeVelocityType type = mode == Mode.Add ? ChangeVelocityType.Add : ChangeVelocityType.Set;

        // Velocity channel: the physics Velocity component — the same smooth path the Blue orb's pull
        // uses, direct and gravity-light (no knockback ×-scaling). A Set is consumed by
        // GenericVelocityInstructionSystem as a plain velocity.set, so a launch here feels identical to
        // the pull it continues. Values are in blocks/s (not the knockback's scaled units).
        if (channel == Channel.Velocity)
        {
            Velocity vel = ctx.store != null ? ctx.store.getComponent(entity, Velocity.getComponentType()) : null;
            if (vel != null)
            {
                // Core-velocity reset first (same-tick, sent in order): a config'd Set only
                // replaces the split-velocity overlay, so accumulated core motion (a long
                // fall, run-up) would otherwise ride through the dash.
                if (cancelMomentum) vel.addInstruction(new Vector3d(), null, ChangeVelocityType.Set);
                vel.addInstruction(new Vector3d(velocity), config, type);
                return;
            }
            // else fall through to knockback for an entity with no physics Velocity component.
        }

        // Knockback channel (default): the engine's own launch pipeline (ApplyPlayerKnockback for
        // players, ApplyKnockback for NPCs → externalVelocity, GRAVITY-affected). So a thrown mob arcs
        // and falls naturally and FallDamageNPCs applies fall damage for free. NB: HackKnockbackValues
        // scales horizontal ×25, so throw values are small.
        Kinematics.knockback(ctx, entity, new Vector3d(velocity), type);
    }
}
