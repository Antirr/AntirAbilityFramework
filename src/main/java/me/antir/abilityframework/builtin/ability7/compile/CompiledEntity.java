package me.antir.abilityframework.builtin.ability7.compile;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.ext.AbilityExtensions;
import me.antir.abilityframework.builtin.ability7.runtime.Hook;

import javax.annotation.Nullable;

/**
 * A compiled owned-entity definition (D9). Which pieces are present decides which components the
 * spawn adds, and so which systems ever see the entity. Motion, timers and event hooks are resolved
 * per state: the top level's, with the state's own merged over them.
 */
public final class CompiledEntity
{
    public enum BodyKind { NONE, MODEL, NPC, PROJECTILE }

    public enum MotionKind { STILL, FOLLOW, TRAVEL, DRIFT, COAST, ORBIT }

    /** What an entity does when its owner leaves without dying: end, wait for them, or ask the host. */
    public enum OwnerAway { END, WAIT, HOST }

    public final int index;
    public final String id;
    public final String[] labels;
    public final long labelMask;

    public final Object2IntMap<String> paramSlots;
    public final String[] paramNames;
    /** Default per param slot, evaluated in the spawner's scope when {@code With} does not set it. */
    public final Expr[] paramDefault;
    public final Object2IntMap<String> varSlots;
    public final VarTable vars;
    public final String[] varNames;
    public final float[] varInitial;
    public final String[] states;
    public final int defaultState;
    /** Per state, run on entering it (not on spawn into the default state) and on leaving it. */
    public final Hook[] onEnterState;
    public final Hook[] onExitState;

    @Nullable
    public final Expr lifetime;
    /** {@code OwnerDeath: End}: ends with OwnerLost when its owner dies. */
    public final boolean endOnOwnerDeath;
    /** {@code Persist}: saved with its chunk and resumed after a load. */
    public final boolean persist;
    public final OwnerAway ownerAway;
    /** Ticking-world seconds a waiting entity waits for its owner. */
    public final float ownerAwaySeconds;

    // ---- body ----
    public final BodyKind body;
    @Nullable
    public final String model;
    public final Expr scale;
    /** {@code Model.Variants}: one picked by weight at each spawn (its asset, a scale on {@link #scale}); null = {@link #model} alone. */
    @Nullable
    public final String[] modelVariants;
    public final float[] variantScale, variantWeight;
    /** {@code Model.Roll}: the body's roll at spawn in DEGREES, a formula read per spawn with the entity's params (a model authored on its side, or a slash thrown at a rolled angle). */
    public final Expr roll;
    /** Half-width of a bounding box the entity is given instead of its model's (or with no model at all), so sweeps and rays find it; 0 = the model's own. */
    public final float hitbox;
    @Nullable
    public final String npcRole;
    @Nullable
    public final String projectile;

    // ---- per state ----
    /** Per state; null = this entity never moves itself. */
    @Nullable
    public final Motion[] motionByState;
    /** Per state: timer intervals and hooks. */
    public final Expr[][] everyInterval;
    public final Hook[][] everyHook;
    /** Most timers any one state has; the size of the timer component's array. */
    public final int maxTimers;
    /** Per state: event id → hook. */
    public final Int2ObjectMap<Hook>[] on;

    // ---- area (null radius = no Area) ----
    @Nullable
    public final Expr areaRadius;
    @Nullable
    public final Expr areaFilter;
    public final Hook areaEnter;
    public final Hook areaLeave;

    /** {@code Structure}: blocks built at spawn and given back at the end; null = none. */
    @Nullable
    public final me.antir.abilityframework.builtin.ability7.world.EntityStructure structure;
    /** {@code Pool}: max (null = no pool), rate per second, and whether it starts paused. */
    @Nullable
    public final Expr poolMax;
    public final Expr poolRate;
    public final boolean poolPaused;

    /** Registered extension components ({@code Clash}, {@code Taming}, ...), attached at spawn. */
    public final AbilityExtensions.PartAttach[] extensionParts;

    // ---- lifecycle hooks ----
    public final Hook onSpawn;
    /** Indexed by end reason ordinal; null where nothing specific is authored. */
    public final Hook[] onEnd;
    public final Hook onEndSuccess;
    public final Hook onEndCancel;
    public final Hook onEndAny;

    CompiledEntity(Builder b)
    {
        this.index = b.index;
        this.id = b.id;
        this.labels = b.labels;
        this.labelMask = b.labelMask;
        this.paramSlots = b.paramSlots;
        this.paramNames = b.paramNames;
        this.paramDefault = b.paramDefault;
        this.varSlots = b.varSlots;
        this.vars = b.vars;
        this.varNames = b.vars.names;
        this.varInitial = b.vars.initial;
        this.states = b.states;
        this.defaultState = b.defaultState;
        this.onEnterState = b.onEnterState;
        this.onExitState = b.onExitState;
        this.lifetime = b.lifetime;
        this.endOnOwnerDeath = b.endOnOwnerDeath;
        this.persist = b.persist;
        this.ownerAway = b.ownerAway;
        this.ownerAwaySeconds = b.ownerAwaySeconds;
        this.body = b.body;
        this.model = b.model;
        this.scale = b.scale;
        this.modelVariants = b.modelVariants;
        this.variantScale = b.variantScale;
        this.variantWeight = b.variantWeight;
        this.roll = b.roll;
        this.hitbox = b.hitbox;
        this.npcRole = b.npcRole;
        this.projectile = b.projectile;
        this.motionByState = b.motionByState;
        this.everyInterval = b.everyInterval;
        this.everyHook = b.everyHook;
        int max = 0;
        for (Expr[] e : b.everyInterval) max = Math.max(max, e.length);
        this.maxTimers = max;
        this.on = b.on;
        this.areaRadius = b.areaRadius;
        this.areaFilter = b.areaFilter;
        this.areaEnter = b.areaEnter;
        this.areaLeave = b.areaLeave;
        this.structure = b.structure;
        this.poolMax = b.poolMax;
        this.poolRate = b.poolRate;
        this.poolPaused = b.poolPaused;
        this.extensionParts = b.extensionParts;
        this.onSpawn = b.onSpawn;
        this.onEnd = b.onEnd;
        this.onEndSuccess = b.onEndSuccess;
        this.onEndCancel = b.onEndCancel;
        this.onEndAny = b.onEndAny;
    }

    public boolean hasTimers() {
        return maxTimers > 0;
    }

    public boolean hasMotion() {
        return motionByState != null;
    }

    public boolean hasPool() {
        return poolMax != null;
    }

    public boolean hasArea() {
        return areaRadius != null;
    }

    public int stateIndex(String name)
    {
        for (int i = 0; i < states.length; i++)
        {
            if (states[i].equals(name)) return i;
        }
        return -1;
    }

    /** The hook for an event in a state, or null. */
    @Nullable
    public Hook on(int state, int event) {
        return on[Math.min(Math.max(state, 0), on.length - 1)].get(event);
    }

    /**
     * One state's motion. {@code distance}/{@code height}/{@code side} place a {@code Follow} relative to
     * the owner's look; {@code speed} drives {@code Travel} (along the facing at spawn or launch) and
     * {@code Drift} (wander).
     */
    /** {@code impact}: a Travel that stops at the first solid block and fires {@code On.Impact} (or ends, unhandled). */
    /**
     * One state's motion. Follow: {@code rate} caps how fast it closes on its station (blocks/s, null = the
     * {@code snap} lerp alone), {@code station} starts it there. Travel: {@code range} non-null aims it, on
     * entering the state, at what the owner's crosshair rests on within that range. Coast: leaves with the
     * velocity it was last swept at, times {@code scale}, within {@code minSpeed}..{@code maxSpeed} (slower
     * than the floor stays put), {@code compass} squaring its heading to the nearest of eight.
     * Orbit: rides a ring round its owner's feet, {@code distance} its radius, {@code height} above the feet, and
     * {@code speed} the seconds per turn (0 parks it), {@code snap} its easing; the owner's live members of one group sit
     * evenly spaced, 1/N of a turn apart.
     */
    public record Motion(MotionKind kind, Expr distance, Expr height, Expr side, Expr speed, Expr gravity, float snap, boolean impact,
                         @Nullable Expr rate, boolean station, @Nullable Expr range, Expr scale, Expr minSpeed, Expr maxSpeed, boolean compass,
                         boolean aroundLatched) {}

    static final class Builder
    {
        int index;
        String id;
        String[] labels = new String[0];
        long labelMask;
        Object2IntMap<String> paramSlots;
        String[] paramNames;
        Expr[] paramDefault;
        Object2IntMap<String> varSlots;
        VarTable vars = VarTable.EMPTY;
        String[] states;
        int defaultState;
        Hook[] onEnterState;
        Hook[] onExitState;
        Expr lifetime;
        boolean endOnOwnerDeath;
        boolean persist;
        OwnerAway ownerAway = OwnerAway.END;
        float ownerAwaySeconds = 60f;
        BodyKind body = BodyKind.NONE;
        String model;
        Expr scale = Expr.ONE;
        String[] modelVariants;
        float[] variantScale = new float[0], variantWeight = new float[0];
        Expr roll = Expr.ZERO;
        float hitbox;
        String npcRole;
        String projectile;
        Motion[] motionByState;
        Expr[][] everyInterval;
        Hook[][] everyHook;
        Int2ObjectMap<Hook>[] on;
        Expr areaRadius;
        Expr areaFilter;
        Hook areaEnter = Hook.EMPTY, areaLeave = Hook.EMPTY;
        me.antir.abilityframework.builtin.ability7.world.EntityStructure structure;
        Expr poolMax;
        Expr poolRate = Expr.ZERO;
        boolean poolPaused;
        AbilityExtensions.PartAttach[] extensionParts = new AbilityExtensions.PartAttach[0];
        Hook onSpawn = Hook.EMPTY;
        Hook[] onEnd;
        Hook onEndSuccess = Hook.EMPTY, onEndCancel = Hook.EMPTY, onEndAny = Hook.EMPTY;

        CompiledEntity build() {
            return new CompiledEntity(this);
        }
    }
}
