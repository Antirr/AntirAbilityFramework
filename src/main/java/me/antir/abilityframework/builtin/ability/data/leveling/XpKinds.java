package me.antir.abilityframework.builtin.ability.data.leveling;

import me.antir.abilityframework.data.Names;

import javax.annotation.Nullable;

/**
 * The moments an ability can earn experience at, interned to ints. Open so a host project can add a
 * kind by interning a name and calling {@link Progression#earn}.
 *
 * <ul>
 * <li>Never cleared on reload: ids below {@link #MASK_WIDTH} are mask bits in derived per-entity
 *     columns and a process-wide union. Kind ids are never persisted.</li>
 * <li>Spellings match {@code MarkerSignal}, but the tables are separate: a marker reaction can change
 *     the hit, a tap only observes it.</li>
 * </ul>
 */
public final class XpKinds
{
    /** Kinds at or above this have no mask bit. */
    public static final int MASK_WIDTH = 64;

    public static final Names NAMES = new Names("experience kind", 1 << 8);

    // ======================== THE ONES THE FRAMEWORK RAISES ========================
    /** Once per real activation, never for a probe. */
    public static final int CAST = intern("Cast");
    public static final int DEALT = intern("Dealt");
    public static final int DAMAGED = intern("Damaged");
    public static final int KILLED = intern("Killed");
    public static final int DIED = intern("Died");
    /** The ability gained a level. Taps on it must redirect ({@link XpTap#to()}). */
    public static final int LEVEL_UP = intern("LevelUp");

    /**
     * Kinds where "this ability did it" has an answer. Decides a tap's default {@code By}; on others
     * {@code "By": "This"} is a diagnostic (it would never fire).
     */
    static final long ATTRIBUTABLE = bit(CAST) | bit(DEALT) | bit(KILLED) | bit(LEVEL_UP);

    /** Kinds with a magnitude (damage, levels gained): {@code Amount} is per unit unless {@code PerHit}. */
    static final long SCALED = bit(DEALT) | bit(DAMAGED) | bit(LEVEL_UP);

    private XpKinds() {}

    /** The id for a kind name, minting one on first sight. */
    public static int intern(String name) {
        return NAMES.intern(name);
    }

    /** The id for a name already interned, or {@link Names#UNKNOWN}. Mints nothing. */
    public static int idOf(@Nullable String name) {
        return NAMES.indexOf(name);
    }

    @Nullable
    public static String nameOf(int kind) {
        return NAMES.name(kind);
    }

    /** The mask bit for a kind, or 0 past {@link #MASK_WIDTH}. */
    public static long bit(int kind) {
        return kind >= 0 && kind < MASK_WIDTH ? 1L << kind : 0L;
    }

    public static boolean isAttributable(int kind) {
        return (ATTRIBUTABLE & bit(kind)) != 0L;
    }

    public static boolean isScaled(int kind) {
        return (SCALED & bit(kind)) != 0L;
    }
}
