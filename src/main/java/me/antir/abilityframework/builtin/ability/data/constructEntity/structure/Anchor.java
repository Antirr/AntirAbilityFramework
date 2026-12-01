package me.antir.abilityframework.builtin.ability.data.constructEntity.structure;

import me.antir.abilityframework.builtin.ability.components.constructEntities.Structure;
import me.antir.abilityframework.builtin.ability.data.world.Blocks;
import com.hypixel.hytale.server.core.universe.world.World;

/**
 * Where a decoration sits inside the structure it decorates: a point in the structure's own terms
 * (the world position is unknown until the construct is raised), with offsets applied on top.
 */
public final class Anchor
{
    public static final byte CENTRE = 0;

    /** The centre dropped to the actual ground (terrain inside an open veil is not at the floor height). */
    public static final byte FLOOR = 1;

    /** From the centre to the wall at the caster's back, along the structure's facing. */
    public static final byte BEHIND = 2;

    /** {@code BackOffset} blocks behind the centre along the facing (capped at the wall). */
    public static final byte STAGE = 3;

    /** A named figure's resolved frame (radius, height, length), so a decoration can fit the shape. */
    public static final byte FIGURE = 4;

    /**
     * How far above the anchor plane the probe climbs for ground a generator raised. Must stay small
     * (at 24 it found a radius-25 dome's inner roof); {@link #headroom} also clamps it under the ceiling.
     */
    private static final int PROBE_UP = 6;

    /** Blocks under the structure's own ceiling the probe stops (one for the shell, one for rounding). */
    private static final int CEILING_GAP = 2;

    /** How far below the plane the probe searches, for floorless structures on slopes. */
    private static final int PROBE_DOWN = 24;

    private Anchor() {}

    public static String nameOf(byte anchor)
    {
        return switch (anchor)
        {
            case FLOOR -> "Floor";
            case BEHIND -> "Behind";
            case STAGE -> "Stage";
            case FIGURE -> "Figure";
            default -> "Centre";
        };
    }

    public static byte of(String name)
    {
        return switch (name)
        {
            case "Centre", "Center" -> CENTRE;
            case "Floor" -> FLOOR;
            case "Behind" -> BEHIND;
            case "Stage" -> STAGE;
            case "Figure" -> FIGURE;
            default -> -1;
        };
    }

    /**
     * Resolves to a world position, writing {@code x, y, z} into {@code into}.
     *
     * @param reach how far {@link #BEHIND}/{@link #STAGE} step: the reference figure's resolved radius,
     *              or the largest one when none is named
     */
    public static void resolve(World world, Structure structure, Decoration decoration,
                               float reach, int[] into)
    {
        int x = structure.centreX;
        int y = structure.centreY;
        int z = structure.centreZ;

        byte anchor = decoration.anchor();
        if (anchor == BEHIND || anchor == STAGE)
        {
            // Step against the octant (the caster's look at raise time), i.e. to the caster's back.
            float step = anchor == STAGE ? Math.min(decoration.backOffset(), reach) : reach;
            double radians = Math.toRadians(structure.octant * 45.0);
            x -= (int) Math.round(Math.sin(radians) * step);
            z -= (int) Math.round(Math.cos(radians) * step);
        }

        x += decoration.offsetX();
        y += decoration.offsetY();
        z += decoration.offsetZ();

        if (anchor == FLOOR || anchor == BEHIND || anchor == STAGE)
        {
            y = ground(world, x, y, z, headroom(structure, x, y, z, reach));
        }

        into[0] = x;
        into[1] = y;
        into[2] = z;
    }

    /**
     * How far above the anchor plane this column may be probed without meeting the structure's own
     * ceiling, treating {@code reach} as a sphere (exact for domes, conservative for boxes). No reach:
     * {@link #PROBE_UP}.
     */
    private static int headroom(Structure structure, int x, int y, int z, float reach)
    {
        if (reach <= 0.0f) return PROBE_UP;

        double dx = x - structure.centreX;
        double dz = z - structure.centreZ;
        double flat = dx * dx + dz * dz;
        if (flat >= (double) reach * reach) return 0;

        int ceiling = structure.centreY + (int) Math.floor(Math.sqrt((double) reach * reach - flat));
        return Math.max(0, Math.min(PROBE_UP, ceiling - CEILING_GAP - y));
    }

    /**
     * The surface this column offers: the top of ground standing on the anchor plane, or the first
     * solid cell beneath it; the plane itself when neither is found (e.g. unloaded).
     *
     * <p>The upward climb (for ground an earlier generator raised) is contiguous: it stops at the first
     * air, so it never mistakes a dome roof or tree canopy for the floor.
     *
     * @param up max climb; see {@link #headroom}
     */
    private static int ground(World world, int x, int y, int z, int up)
    {
        int top = Integer.MIN_VALUE;
        for (int dy = 0; dy <= up; dy++)
        {
            int at = y + dy;

            long here = Blocks.stateAt(world, x, at, z);
            // Not loaded cannot be called contiguous.
            if (here == Blocks.NOT_LOADED) break;
            if (Blocks.stateId(here) == Blocks.air()) break;

            top = at;
        }
        if (top != Integer.MIN_VALUE) return top + 1;

        for (int dy = -1; dy >= -PROBE_DOWN; dy--)
        {
            int at = y + dy;
            if (at < 0) break;

            long here = Blocks.stateAt(world, x, at, z);
            if (here == Blocks.NOT_LOADED) continue;
            if (Blocks.stateId(here) == Blocks.air()) continue;

            return at + 1;
        }
        return y;
    }
}
