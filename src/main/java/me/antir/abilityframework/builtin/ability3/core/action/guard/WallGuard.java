package me.antir.abilityframework.builtin.ability3.core.action.guard;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.physics.component.Velocity;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.data.data.DataKeys;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.FailReason;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.util.WallKeys;
import me.antir.abilityframework.builtin.ability3.world.BlockOps;
import org.joml.Vector3d;

/**
 * Finds a wall the caster is in contact with and publishes directions for a launch to use. The probe
 * half of a wall jump; the launch half is an ordinary {@code ApplyVelocity} with
 * {@code "Space": "Data"}, so nothing here knows about velocity, channels or knockback.
 *
 * <h2>What counts as a wall</h2>
 * Any solid block within {@code Distance} in one of the four horizontal directions — INCLUDING one
 * straight out to your side. Facing it is not required and by default not even preferred, because the
 * movement this serves is running along a wall while looking mostly where you are going. Requiring a
 * head-on look (the obvious first cut, and what a naive port of a look-threshold check gives you)
 * makes exactly the useful case impossible: you cannot sprint up a corridor and kick off its side,
 * since aiming at the wall means no longer running down the corridor.
 *
 * <p>When several walls qualify — an inside corner — the winner is the one the caster is moving into
 * most directly, falling back to look direction when they are not moving. That is the wall your
 * momentum is about to bury you in, which is the one you want to kick.
 *
 * <p>{@code Facing} remains available as a minimum alignment for content that does want a deliberate
 * head-on kick, but defaults to {@code -1} (accept any adjacent wall).
 *
 * <h2>What it publishes</h2>
 * All on the caster's {@link AbilityData}, all consumable by {@code ApplyVelocity Space Data}:
 * <ul>
 *   <li>{@link WallKeys#NORMAL} ({@code X}/{@code Y}/{@code Z}) — the outward normal, pointing away
 *       from the wall. A launch along this is the "off the wall" component.</li>
 *   <li>{@link WallKeys#LAUNCH} ({@code X}/{@code Y}/{@code Z}) — the normal blended with the
 *       caster's LOOK flattened along the wall face, weighted by how much they are NOT facing the
 *       wall. Look straight at it and this is exactly the normal, so the kick throws you dead
 *       backwards off the surface; look along it and the launch carries you onward, which is what
 *       makes the jumps chain and what makes them worth using as mobility. {@code Along} is the
 *       ceiling on that carry, not a flat amount.</li>
 *   <li>{@link WallKeys#FACING} — how squarely the caster faces the wall, for content that wants to
 *       branch on it.</li>
 *   <li>{@link WallKeys#SIDE} — {@code +1} if the wall is on the caster's right, {@code -1} left,
 *       so an animation can pick a hand without the launch having to report it.</li>
 * </ul>
 *
 * <p>Nothing is published on a miss — the keys are removed, so a stale wall can never steer a later
 * jump. An unloaded chunk reads as EMPTY (the opposite of {@code AirborneGuard}'s safe default):
 * denying a jump is recoverable, launching off a wall that may not exist is not.
 *
 * <pre>{"Type": "Wall", "Distance": 0.9, "Along": 1.0}</pre>
 */
public class WallGuard implements Action
{
    /** The four horizontal probes: {@code {probeX, probeZ, normalX, normalZ}} — the normal is the reverse. */
    private static final double[][] DIRECTIONS = {
        {1.0, 0.0, -1.0, 0.0},
        {-1.0, 0.0, 1.0, 0.0},
        {0.0, 1.0, 0.0, -1.0},
        {0.0, -1.0, 0.0, 1.0},
    };

    public static final BuilderCodec<WallGuard> CODEC = BuilderCodec.builder(WallGuard.class, WallGuard::new)
        .append(new KeyedCodec<>("Distance", ScaledFloat.CODEC), (c, v) -> c.distance = v, c -> c.distance)
        .documentation("How far from the caster's centre to probe (default 0.9 — just outside a player's own "
            + "box, so it means \"touching\" rather than \"near\").").add()
        .append(new KeyedCodec<>("Facing", ScaledFloat.CODEC), (c, v) -> c.facing = v, c -> c.facing)
        .documentation("Minimum alignment between the caster's look and the wall, -1 to 1. Default -1 accepts "
            + "ANY adjacent wall including one straight to the side, which is what wall-running wants. Raise "
            + "it only for content that should require a deliberate head-on kick.").add()
        .append(new KeyedCodec<>("Height", ScaledFloat.CODEC), (c, v) -> c.height = v, c -> c.height)
        .documentation("Height above the caster's feet to probe at (default 1.0 — chest height, so a "
            + "one-block ledge underfoot is ground to stand on, not a wall to kick).").add()
        .append(new KeyedCodec<>("Along", ScaledFloat.CODEC), (c, v) -> c.along = v, c -> c.along)
        .documentation("How much of the caster's LOOK (flattened along the wall face) is blended into the "
            + "published Launch direction, 0 to 1. Default 1.0. Automatically scaled down by how squarely "
            + "the caster faces the wall, so this is the ceiling reached when looking ALONG it, not a flat "
            + "amount: looking straight at a wall always launches dead backwards off it however high this "
            + "is, and 0 pins Launch to the plain normal always.").add()
        .append(new KeyedCodec<>("Present", Codec.BOOLEAN), (c, v) -> c.present = v == null || v, c -> c.present)
        .documentation("Whether a wall must be present (default true); false passes only in open air.").add()
        .build();

    private ScaledFloat distance = ScaledFloat.of(0.9f);
    private ScaledFloat facing = ScaledFloat.of(-1.0f);
    private ScaledFloat height = ScaledFloat.of(1.0f);
    private ScaledFloat along = ScaledFloat.of(1.0f);
    private boolean present = true;

    /** Interned at link, not class-load: the tag index is not up while classes load for registration. */
    private transient int keyNormalX;
    private transient int keyNormalY;
    private transient int keyNormalZ;
    private transient int keyLaunchX;
    private transient int keyLaunchY;
    private transient int keyLaunchZ;
    private transient int keyFacing;
    private transient int keySide;

    public WallGuard() {}

    /**
     * Side-effect free in the sense the framework means it, despite publishing: this flag gates
     * whether {@code If} may PROBE an action, and what disqualifies a probe is CONSUMING something
     * (a charge, a once-per-cast token) so that asking twice answers differently. Nothing here is
     * consumed — the probe is idempotent and costs four block reads.
     *
     * <p>It has to be probeable, because publishing is the point of probing it: an {@code If} on this
     * is how a program asks "is there a wall" and hands the direction to its {@code Then} branch in
     * one step.
     */
    @Override
    public boolean sideEffectFree() {
        return true;
    }

    @Override
    public void link(LinkContext ctx)
    {
        distance.resolve(ctx, "Distance");
        distance.validateRange(ctx, "Distance", 0.1f, 8.0f);
        facing.resolve(ctx, "Facing");
        height.resolve(ctx, "Height");
        along.resolve(ctx, "Along");
        keyNormalX = DataKeys.intern(WallKeys.NORMAL + "X");
        keyNormalY = DataKeys.intern(WallKeys.NORMAL + "Y");
        keyNormalZ = DataKeys.intern(WallKeys.NORMAL + "Z");
        keyLaunchX = DataKeys.intern(WallKeys.LAUNCH + "X");
        keyLaunchY = DataKeys.intern(WallKeys.LAUNCH + "Y");
        keyLaunchZ = DataKeys.intern(WallKeys.LAUNCH + "Z");
        keyFacing = DataKeys.intern(WallKeys.FACING);
        keySide = DataKeys.intern(WallKeys.SIDE);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        Ref<EntityStore> caster = ctx.caster;
        TransformComponent transform = caster != null && caster.isValid()
            ? ctx.commandBuffer.getComponent(caster, TransformComponent.getComponentType())
            : null;
        if (transform == null)
        {
            if (present) ctx.fail(FailReason.GUARD, "Wall");
            return;
        }

        // Look flattened to the level plane: a wall is a horizontal thing, and pitching at the sky
        // must not change which wall is chosen or how squarely you read as facing it.
        double lookX = 0.0;
        double lookZ = 1.0;
        HeadRotation head = ctx.commandBuffer.getComponent(caster, HeadRotation.getComponentType());
        if (head != null)
        {
            Vector3d direction = head.getDirection();
            double flat = Math.sqrt(direction.x * direction.x + direction.z * direction.z);
            if (flat > 1.0e-6)
            {
                lookX = direction.x / flat;
                lookZ = direction.z / flat;
            }
        }

        // Selection basis: where the caster is actually TRAVELLING, because that is the wall about to
        // stop them. Falls back to the look when they are barely moving.
        double travelX = lookX;
        double travelZ = lookZ;
        boolean moving = false;
        Velocity velocity = ctx.commandBuffer.getComponent(caster, Velocity.getComponentType());
        if (velocity != null)
        {
            Vector3d motion = new Vector3d(velocity.getClientVelocity());
            if (motion.x * motion.x + motion.z * motion.z < 0.25) motion.set(velocity.getVelocity());
            double flat = Math.sqrt(motion.x * motion.x + motion.z * motion.z);
            if (flat >= 0.5)
            {
                travelX = motion.x / flat;
                travelZ = motion.z / flat;
                moving = true;
            }
        }

        Vector3d position = transform.getPosition();
        float reach = ctx.scaled(distance);
        int probeY = (int) Math.floor(position.y + ctx.scaled(height));
        BlockOps blocks = new BlockOps(ctx.world);
        int air = BlockOps.airBlockId();

        double bestDot = -Double.MAX_VALUE;
        double normalX = 0.0;
        double normalZ = 0.0;
        boolean found = false;
        for (double[] direction : DIRECTIONS)
        {
            int x = (int) Math.floor(position.x + direction[0] * reach);
            int z = (int) Math.floor(position.z + direction[1] * reach);
            int id = blocks.blockId(x, probeY, z);
            // MIN_VALUE = unloaded, treated as empty.
            if (id == Integer.MIN_VALUE || id == air || id == 0) continue;

            double dot = travelX * direction[0] + travelZ * direction[1];
            if (dot > bestDot)
            {
                bestDot = dot;
                normalX = direction[2];
                normalZ = direction[3];
                found = true;
            }
        }

        AbilityData data = ctx.ensureComponent(caster, AbilityData.getComponentType());
        if (!found)
        {
            clear(data);
            if (present) ctx.fail(FailReason.GUARD, "Wall");
            return;
        }

        double facingDot = lookX * -normalX + lookZ * -normalZ;
        if (!present || facingDot < ctx.scaled(facing))
        {
            clear(data);
            ctx.fail(FailReason.GUARD, "Wall");
            return;
        }

        // The onward component: the caster's LOOK with everything pointing into the wall removed,
        // leaving only the part running along its face. Look rather than travel, because this is the
        // direction the player is deliberately choosing — the wall they kick is decided by momentum,
        // but where they go afterwards should be decided by aim.
        double intoWall = lookX * -normalX + lookZ * -normalZ;
        double alongX = lookX - intoWall * -normalX;
        double alongZ = lookZ - intoWall * -normalZ;
        double alongLength = Math.sqrt(alongX * alongX + alongZ * alongZ);

        // Blend scaled by how much the caster is NOT facing the wall. Looking straight at it gives
        // zero onward carry, so the kick is dead backwards off the surface — the intuitive result,
        // and what the previous version got wrong by substituting an arbitrary sideways vector for
        // the (correctly) degenerate along-component, sending a head-on kick randomly left or right.
        // Looking along the wall gives full carry, which is what makes it usable as mobility.
        float blend = Math.max(0.0f, Math.min(1.0f, ctx.scaled(along)))
            * (1.0f - (float) Math.max(0.0, Math.min(1.0, facingDot)));

        double launchX = normalX;
        double launchZ = normalZ;
        if (alongLength > 1.0e-4 && blend > 0.0f)
        {
            launchX += (alongX / alongLength) * blend;
            launchZ += (alongZ / alongLength) * blend;
            double launchLength = Math.sqrt(launchX * launchX + launchZ * launchZ);
            if (launchLength > 1.0e-6)
            {
                launchX /= launchLength;
                launchZ /= launchLength;
            }
        }

        data.setNumber(keyNormalX, normalX);
        data.setNumber(keyNormalY, 0.0);
        data.setNumber(keyNormalZ, normalZ);
        data.setNumber(keyLaunchX, launchX);
        data.setNumber(keyLaunchY, 0.0);
        data.setNumber(keyLaunchZ, launchZ);
        data.setNumber(keyFacing, facingDot);
        // Which hand the wall is on, from the caster's own facing: right-hand vector is (-lookZ, lookX),
        // and the wall lies opposite its outward normal.
        data.setNumber(keySide, (-lookZ * -normalX + lookX * -normalZ) > 0.0 ? 1.0 : -1.0);
        if (!moving) data.setNumber(keyFacing, facingDot);
    }

    /** A stale direction must never steer a later jump, so a miss removes rather than leaves. */
    private void clear(AbilityData data)
    {
        data.removeNumber(keyNormalX);
        data.removeNumber(keyNormalY);
        data.removeNumber(keyNormalZ);
        data.removeNumber(keyLaunchX);
        data.removeNumber(keyLaunchY);
        data.removeNumber(keyLaunchZ);
        data.removeNumber(keyFacing);
        data.removeNumber(keySide);
    }
}
