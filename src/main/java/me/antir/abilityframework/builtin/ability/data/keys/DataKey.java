package me.antir.abilityframework.builtin.ability.data.keys;

/**
 * A typed, registered slot for data the framework itself knows nothing about. Registration is
 * code-only; an ability file only decides whether the ability declares the key. For an ability that
 * does not, a write is dropped and a read returns {@link #identity()} (not an error).
 */
public final class DataKey
{
    public static final DataKey[] EMPTY_ARRAY = new DataKey[0];

    /** Where a key's value lives, and therefore what deletes it. */
    public enum Scope
    {
        /** Dies with the cast. Lives on {@code AbilityContext}. */
        CAST,
        /** Outlives the cast, per entity. Lives on {@code AbilityDataComponent}. */
        ENTITY
    }

    /**
     * How long an ENTITY-scoped value lasts; ignored for CAST. Saving and clearing on death are
     * independent: an unsaved key still survives death unless {@link #clearedOnDeath()}.
     */
    public enum Lifetime
    {
        /** Saved, restored next session, untouched by death. The default. */
        PERSISTENT(true, false),
        /** Saved, but emptied when its holder dies (per-life state). */
        RESPAWNING(true, true),
        /** Never saved, and emptied on death. */
        SESSION(false, true);

        private final boolean saved;
        private final boolean clearedOnDeath;

        Lifetime(boolean saved, boolean clearedOnDeath)
        {
            this.saved = saved;
            this.clearedOnDeath = clearedOnDeath;
        }

        /** Whether {@code AbilityDataComponent}'s codec writes this key out at all. */
        public boolean saved() {
            return this.saved;
        }

        /** Whether {@code AbilityDataSystems.Death} drops it when its holder dies. */
        public boolean clearedOnDeath() {
            return this.clearedOnDeath;
        }
    }

    private final int id;
    private final String name;
    private final Scope scope;
    private final Lifetime lifetime;
    private final float identity;
    private final float min;
    private final float max;

    /** Public only for {@code AbilityVocabulary}, which owns the id space. Nothing else should build one. */
    public DataKey(int id, String name, Scope scope, Lifetime lifetime, float identity, float min, float max)
    {
        this.id = id;
        this.name = name;
        this.scope = scope;
        this.lifetime = lifetime != null ? lifetime : Lifetime.PERSISTENT;
        this.identity = identity;
        this.min = min;
        this.max = max;
    }

    public int id() {
        return this.id;
    }

    public String name() {
        return this.name;
    }

    public Scope scope() {
        return this.scope;
    }

    public Lifetime lifetime() {
        return this.lifetime;
    }

    /** Whether this key's value belongs on disk. Always false for CAST keys. */
    public boolean isSaved() {
        return this.scope == Scope.ENTITY && this.lifetime.saved();
    }

    /** Whether the death sweep drops this key. CAST keys are gone long before it runs. */
    public boolean isClearedOnDeath() {
        return this.scope == Scope.ENTITY && this.lifetime.clearedOnDeath();
    }

    /**
     * The read value for an ability that does not declare this key: 1 for multiplicative keys, 0 for
     * additive ones, so an undeclared key composes as a no-op.
     */
    public float identity() {
        return this.identity;
    }

    public boolean isCast() {
        return this.scope == Scope.CAST;
    }

    /** Clamps into the authored bounds. Applied on every write, never on a read. */
    public float clamp(float value)
    {
        if (value < this.min) return this.min;
        return value > this.max ? this.max : value;
    }

    @Override
    public String toString() {
        return this.name + "(" + this.scope + "/" + this.lifetime + ")";
    }
}
