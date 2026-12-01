package me.antir.abilityframework.builtin.ability.data;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability.data.program.AbilityStates;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;

import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * One ability an entity knows, with everything true of it because this entity knows it (level, xp,
 * flags, stance, claims, unlocked moves). A new per-ability fact is a field here.
 *
 * <ul>
 * <li>Keyed by an {@link AbilityKey}, compared with {@code ==}. Only its name persists: the index
 *     shifts with the asset set.</li>
 * <li>Kept alive by claims: {@link #FLAG_PLAYER} is the owner's own; {@link #getSources()} holds system
 *     claims ({@code "trait:Six_Eyes"}, {@code "tree:Limitless/3"}). Revoking a source drops only that
 *     claim; the row survives while any other remains.</li>
 * </ul>
 */
public final class LearnedAbility
{
    public static final LearnedAbility[] EMPTY_ARRAY = new LearnedAbility[0];

    public static final int DEFAULT_LEVEL = 1;

    private static final String[] NO_SOURCES = new String[0];

    /** The owner's own claim, set by a learn with no source. */
    public static final int FLAG_PLAYER = 1;
    /** Switched off by the owner; keeps the row, level and loadout placement. */
    public static final int FLAG_DISABLED = 1 << 1;
    /** Presentation only; the framework never reads it. */
    public static final int FLAG_FAVOURITE = 1 << 2;

    private AbilityKey key = AbilityKey.NONE;
    private int level = DEFAULT_LEVEL;

    /** A float because xp taps can grant fractions (e.g. 0.25 per point of damage dealt). */
    private float experience;
    private int flags;
    private String[] sources = NO_SOURCES;

    /**
     * The stance by name (empty = the ability's default). Lives on the library row so it survives
     * re-slotting and works for item-bound abilities; persisted by name because indexes renumber.
     */
    private String state = "";

    /** Cache of {@link #state} resolved against the compiled table, invalidated by registry generation. */
    private transient int stateIndex = -1;
    private transient int stateGeneration = -1;

    /**
     * Bit per gated move this owner has unlocked. {@code MoveBinds} bakes each move's gate bit so a
     * press tests {@code (gateBit & unlockedMoves) == gateBit}; ungated moves have bit zero.
     */
    private long unlockedMoves;

    public LearnedAbility() {}

    public LearnedAbility(AbilityKey key, int level)
    {
        this.key = key != null ? key : AbilityKey.NONE;
        this.level = Math.max(1, level);
    }

    public LearnedAbility(@Nullable String id, int level)
    {
        this(AbilityKey.of(id), level);
    }

    // ======================== IDENTITY ========================
    public AbilityKey key() {
        return this.key;
    }

    /** The key's name, as persisted. */
    public String id() {
        return this.key.name();
    }

    public void setId(@Nullable String id)
    {
        this.key = AbilityKey.of(id);
    }

    public boolean is(@Nullable AbilityKey key) {
        return this.key == key;
    }

    public boolean is(@Nullable String abilityId) {
        return this.key.is(abilityId);
    }

    // ======================== PROGRESSION ========================
    public int level() {
        return this.level;
    }

    /** Floored at 1. */
    public void setLevel(int level)
    {
        this.level = Math.max(1, level);
    }

    public float experience() {
        return this.experience;
    }

    public void setExperience(float experience)
    {
        this.experience = experience > 0.0f ? experience : 0.0f;
    }

    // ======================== STANCE ========================
    public String state() {
        return this.state;
    }

    /** The stance as an index into {@code states}; a renamed or removed stance falls back to the default. */
    public int stateIndex(AbilityStates states)
    {
        int generation = ProgramRegistry.generation();
        if (this.stateGeneration == generation && this.stateIndex >= 0) return this.stateIndex;

        int resolved = this.state.isEmpty() ? AbilityStates.UNKNOWN : states.indexOf(this.state);
        if (resolved == AbilityStates.UNKNOWN) resolved = states.defaultIndex();

        this.stateIndex = resolved;
        this.stateGeneration = generation;
        return resolved;
    }

    /** @return whether the stance changed */
    public boolean setState(@Nullable String state)
    {
        String value = state != null ? state : "";
        if (this.state.equals(value)) return false;

        this.state = value;
        this.stateGeneration = -1;
        return true;
    }

    // ======================== FLAGS ========================
    public int flags() {
        return this.flags;
    }

    public boolean has(int flag) {
        return (this.flags & flag) != 0;
    }

    /** @return whether the flag changed */
    public boolean set(int flag, boolean value)
    {
        int next = value ? this.flags | flag : this.flags & ~flag;
        if (next == this.flags) return false;
        this.flags = next;
        return true;
    }

    public boolean isEnabled() {
        return (this.flags & FLAG_DISABLED) == 0;
    }

    public boolean setEnabled(boolean value)
    {
        return set(FLAG_DISABLED, !value);
    }

    // ======================== MOVE UNLOCKS ========================
    public long unlockedMoves() {
        return this.unlockedMoves;
    }

    public void setUnlockedMoves(long unlockedMoves)
    {
        this.unlockedMoves = unlockedMoves;
    }

    public boolean isMoveUnlocked(int moveIndex) {
        return moveIndex >= 0 && moveIndex < 64 && (this.unlockedMoves & (1L << moveIndex)) != 0L;
    }

    /** @return whether it was still closed */
    public boolean unlockMove(int moveIndex)
    {
        if (moveIndex < 0 || moveIndex >= 64) return false;

        long bit = 1L << moveIndex;
        if ((this.unlockedMoves & bit) != 0L) return false;
        this.unlockedMoves |= bit;
        return true;
    }

    public void unlockAllMoves()
    {
        this.unlockedMoves = -1L;
    }

    // ======================== CLAIMS ========================
    /** In insertion order; never null. */
    public String[] getSources() {
        return this.sources;
    }

    public void setSources(@Nullable String[] sources)
    {
        this.sources = sources != null ? sources : NO_SOURCES;
    }

    public boolean isPlayerOwned() {
        return (this.flags & FLAG_PLAYER) != 0;
    }

    public boolean hasSource(@Nullable String source)
    {
        if (source == null) return false;
        for (String held : this.sources)
        {
            if (held.equalsIgnoreCase(source)) return true;
        }
        return false;
    }

    /**
     * A null or empty source is the owner's claim ({@link #FLAG_PLAYER}).
     *
     * @return whether this claim was new
     */
    public boolean addSource(@Nullable String source)
    {
        if (source == null || source.isEmpty()) return set(FLAG_PLAYER, true);
        if (hasSource(source)) return false;

        int at = this.sources.length;
        this.sources = Arrays.copyOf(this.sources, at + 1);
        this.sources[at] = source;
        return true;
    }

    /**
     * A null source drops the owner's claim.
     *
     * @return whether the claim was held
     */
    public boolean removeSource(@Nullable String source)
    {
        if (source == null || source.isEmpty()) return set(FLAG_PLAYER, false);

        for (int i = 0; i < this.sources.length; i++)
        {
            if (!this.sources[i].equalsIgnoreCase(source)) continue;

            String[] next = new String[this.sources.length - 1];
            System.arraycopy(this.sources, 0, next, 0, i);
            System.arraycopy(this.sources, i + 1, next, i, next.length - i);
            this.sources = next;
            return true;
        }
        return false;
    }

    /** No owner claim and no system claim: a revoke drops the row. */
    public boolean isOrphaned() {
        return (this.flags & FLAG_PLAYER) == 0 && this.sources.length == 0;
    }

    public LearnedAbility copy()
    {
        LearnedAbility copy = new LearnedAbility();
        copy.key = this.key;
        copy.level = this.level;
        copy.experience = this.experience;
        copy.flags = this.flags;
        copy.sources = this.sources.length == 0 ? NO_SOURCES : this.sources.clone();
        copy.state = this.state;
        copy.unlockedMoves = this.unlockedMoves;
        return copy;
    }

    @Override
    public String toString() {
        return "LearnedAbility{" + this.key + " lv" + this.level + (isEnabled() ? "" : " disabled") + "}";
    }

    // ======================== PERSISTENCE ========================
    // One document per row. Every field but the id is omitted at its default.
    public static final BuilderCodec<LearnedAbility> CODEC = BuilderCodec.builder(LearnedAbility.class, LearnedAbility::new)
        .append(new KeyedCodec<>("Id", Codec.STRING, true), LearnedAbility::setId, LearnedAbility::id)
        .documentation("The ability id as written. The row's identity — interned indexes are a runtime cache and never persist.").add()
        .append(new KeyedCodec<>("Level", Codec.INTEGER), (r, v) -> r.level = v != null ? Math.max(1, v) : DEFAULT_LEVEL, r -> r.level == DEFAULT_LEVEL ? null : r.level)
        .documentation("Current level; omitted at 1.").add()
        .append(new KeyedCodec<>("Xp", Codec.FLOAT), (r, v) -> r.setExperience(v != null ? v : 0.0f),
            r -> r.experience == 0.0f ? null : r.experience)
        .documentation("Experience banked toward the next level; omitted at 0. Fractional, because a "
            + "per-damage tap is worth a fraction of a point per hit.").add()
        .append(new KeyedCodec<>("Flags", Codec.INTEGER), (r, v) -> r.flags = v != null ? v : 0, r -> r.flags == 0 ? null : r.flags)
        .documentation("Bit 0 the owner's own claim, bit 1 switched off, bit 2 favourited.").add()
        .append(new KeyedCodec<>("Sources", Codec.STRING_ARRAY), LearnedAbility::setSources, r -> r.sources.length == 0 ? null : r.sources)
        .documentation("System claims keeping this row alive (\"trait:Six_Eyes\"); omitted when the owner learned it themselves.").add()
        .append(new KeyedCodec<>("State", Codec.STRING), LearnedAbility::setState, r -> r.state.isEmpty() ? null : r.state)
        .documentation("The stance this ability is in, by name; omitted for the ability's default.").add()
        .append(new KeyedCodec<>("Moves", Codec.LONG), (r, v) -> r.unlockedMoves = v != null ? v : 0L,
            r -> r.unlockedMoves == 0L ? null : r.unlockedMoves)
        .documentation("Bit per move whose Unlock gate this owner has satisfied; omitted when none has one.").add()
        .build();
}
