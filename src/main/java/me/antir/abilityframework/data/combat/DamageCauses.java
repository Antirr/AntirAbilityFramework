package me.antir.abilityframework.data.combat;

import com.hypixel.hytale.server.core.modules.entity.damage.DamageCause;

import javax.annotation.Nullable;

/**
 * Reading the damage-cause hierarchy, safely and from anywhere.
 *
 * <p>Causes are a tree, not a flat enum: {@code Bludgeoning} and {@code Slashing} declare
 * {@code "Inherits": "Physical"}, and a mod's {@code Icy} declares {@code CursedTrait}. Almost every
 * useful question about a hit is therefore about a FAMILY — "was that physical", "was that a cursed
 * trait" — and answering it means walking the chain rather than comparing one index.
 *
 * <p>Two callers needed exactly that walk ({@code Cause.<Id>} and a reaction's own declared filter)
 * and a third will, so it lives here instead of being copied. Everything is defensive about the asset
 * store not being up: a compile can run before the cause table loads, and the honest answer then is
 * "no", never an exception out of a damage dispatch.
 */
public final class DamageCauses
{
    /** How far up a chain to walk before giving up. Matches the engine's own cap in {@code DamageCause}. */
    private static final int MAX_DEPTH = 8;

    /** What {@link #indexOf} answers for a cause nothing has declared. */
    public static final int UNKNOWN = -1;

    private DamageCauses() {}

    /** The asset index for a cause id, or {@link #UNKNOWN} — including when the table is not up yet. */
    public static int indexOf(@Nullable String causeId)
    {
        if (causeId == null || causeId.isEmpty()) return UNKNOWN;
        try
        {
            int index = DamageCause.getAssetMap().getIndex(causeId);
            return index == Integer.MIN_VALUE ? UNKNOWN : index;
        }
        catch (RuntimeException | LinkageError e)
        {
            return UNKNOWN;
        }
    }

    /**
     * Whether {@code hitCause} IS {@code family}, or descends from it.
     *
     * <p>The same walk the engine's own elemental reaction system does to resolve a trigger element,
     * which is what makes a cause added later under an existing family answer every filter already
     * written against that family.
     */
    public static boolean isA(int hitCause, int family)
    {
        if (family < 0 || hitCause < 0) return false;
        if (hitCause == family) return true;

        try
        {
            DamageCause cause = DamageCause.getAssetMap().getAsset(hitCause);
            for (int depth = 0; cause != null && depth < MAX_DEPTH; depth++)
            {
                String parent = cause.getInherits();
                if (parent == null) return false;

                if (DamageCause.getAssetMap().getIndex(parent) == family) return true;
                cause = DamageCause.getAssetMap().getAsset(parent);
            }
        }
        catch (RuntimeException | LinkageError ignored)
        {
            // Asked before the table was up, or about a cause a reload took away. A filter that
            // cannot place the hit declines it rather than passing it.
        }
        return false;
    }

    /** As {@link #isA}, by name. For diagnostics and commands — never a damage path. */
    public static boolean isA(int hitCause, @Nullable String family) {
        return isA(hitCause, indexOf(family));
    }

    @Nullable
    public static String nameOf(int causeIndex)
    {
        try
        {
            DamageCause cause = DamageCause.getAssetMap().getAsset(causeIndex);
            return cause != null ? cause.getId() : null;
        }
        catch (RuntimeException | LinkageError e)
        {
            return null;
        }
    }
}
