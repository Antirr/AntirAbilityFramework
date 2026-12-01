package me.antir.abilityframework.builtin.ability.data.leveling;

import me.antir.abilityframework.builtin.ability.data.actions.ActionList;

import javax.annotation.Nullable;

/**
 * One ability's compiled progression: the XP curve, taps that earn it, and level and acquisition
 * hooks. Immutable, held on {@code ProgramRegistry.Compiled} (levelling is per ability, not per move).
 *
 * <ul>
 * <li>The curve is baked at compile against {@code MaxLevel}, so a grant is array indexing and a bad
 *     curve is a load diagnostic.</li>
 * <li>{@code OnLearned}/{@code OnRevoked} are not level-one hooks: a learn writes a row at whatever
 *     level was granted rather than climbing to it.</li>
 * <li>{@link #NONE} is shared by every ability that does not level.</li>
 * </ul>
 */
public final class Leveling
{
    private static final float[] NO_CURVE = new float[0];

    /** For an ability with no {@code Leveling} block and no {@code MaxLevel}. */
    public static final Leveling NONE = new Leveling(1, NO_CURVE,
        XpTap.EMPTY_ARRAY, 0L, LevelHook.EMPTY_ARRAY, LevelHook.EMPTY_ARRAY,
        ActionList.EMPTY, ActionList.EMPTY);

    private final int maxLevel;

    /** XP to advance from a level, indexed by {@code level - 1}. Length {@code maxLevel}, last unused. */
    private final float[] toNext;

    private final XpTap[] taps;

    /** Union of tap kinds, the fast reject. */
    private final long tapMask;

    private final LevelHook[] hooks;

    /** {@code OnLevelDown}: authored undo of {@link #hooks}; it cannot be derived from them. */
    private final LevelHook[] downHooks;

    private final ActionList onLearned;

    private final ActionList onRevoked;

    public Leveling(int maxLevel, float[] toNext, XpTap[] taps, long tapMask,
                    LevelHook[] hooks, LevelHook[] downHooks, ActionList onLearned, ActionList onRevoked)
    {
        this.maxLevel = Math.max(1, maxLevel);
        this.toNext = toNext != null ? toNext : NO_CURVE;
        this.taps = taps != null ? taps : XpTap.EMPTY_ARRAY;
        this.tapMask = tapMask;
        this.hooks = hooks != null ? hooks : LevelHook.EMPTY_ARRAY;
        this.downHooks = downHooks != null ? downHooks : LevelHook.EMPTY_ARRAY;
        this.onLearned = onLearned != null ? onLearned : ActionList.EMPTY;
        this.onRevoked = onRevoked != null ? onRevoked : ActionList.EMPTY;
    }

    // ======================== THE CURVE ========================
    public int maxLevel() {
        return this.maxLevel;
    }

    /** Whether this ability can be levelled at all: a cap above one and a curve to climb. */
    public boolean levels() {
        return this.maxLevel > 1 && this.toNext.length != 0;
    }

    /** XP required to advance from {@code level}, or 0 at the cap (use {@link #progress} to divide). */
    public float toNext(int level)
    {
        if (level >= this.maxLevel || level < 1) return 0.0f;
        int index = level - 1;
        return index < this.toNext.length ? this.toNext[index] : 0.0f;
    }

    /** How far through the current level a banked amount sits, 0..1; 1 at the cap. */
    public float progress(int level, float banked)
    {
        float needed = toNext(level);
        if (needed <= 0.0f) return 1.0f;
        float fraction = banked / needed;
        return fraction < 0.0f ? 0.0f : Math.min(fraction, 1.0f);
    }

    // ======================== TAPS ========================
    public XpTap[] taps() {
        return this.taps;
    }

    public long tapMask() {
        return this.tapMask;
    }

    public boolean declares(int kind) {
        return (this.tapMask & XpKinds.bit(kind)) != 0L;
    }

    // ======================== HOOKS ========================
    public LevelHook[] hooks() {
        return this.hooks;
    }

    /** The {@code OnLevelDown} entries, run per level lost. */
    public LevelHook[] downHooks() {
        return this.downHooks;
    }

    // ======================== ACQUISITION ========================
    public ActionList onLearned() {
        return this.onLearned;
    }

    public boolean hasOnLearned() {
        return !this.onLearned.isEmpty();
    }

    public ActionList onRevoked() {
        return this.onRevoked;
    }

    public boolean hasOnRevoked() {
        return !this.onRevoked.isEmpty();
    }

    /** True when this says nothing: {@link #NONE}, or a bare {@code MaxLevel}. */
    public boolean isEmpty()
    {
        return !levels() && this.taps.length == 0 && this.hooks.length == 0 && this.downHooks.length == 0
            && this.onLearned.isEmpty() && this.onRevoked.isEmpty();
    }

    public static Leveling of(@Nullable Leveling leveling) {
        return leveling != null ? leveling : NONE;
    }

    @Override
    public String toString()
    {
        return "Leveling{max " + this.maxLevel + ", " + this.taps.length + " taps, "
            + this.hooks.length + " hooks}";
    }
}
