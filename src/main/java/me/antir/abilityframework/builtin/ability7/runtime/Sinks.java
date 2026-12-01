package me.antir.abilityframework.builtin.ability7.runtime;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.splitvelocity.VelocityConfig;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.core.status.Status;
import me.antir.abilityframework.builtin.ability7.core.status.StatusType;

import javax.annotation.Nullable;

import java.util.Arrays;

/**
 * World writes, deferred (D3). Ops append here; {@code SinkFlushSystem} applies them in a fixed order
 * (velocity → damage → stats → effects → status → spawn) after the tick's hooks have run. Reads in a
 * hook therefore see the world as of the start of the tick, which is what makes hooks deterministic.
 *
 * <p>Struct-of-arrays, grown by doubling and reused every tick; nothing here allocates in steady state
 * except spawn param snapshots, which become the spawned entity's own arrays.
 */
public final class Sinks
{
    // ---- velocity ----
    @SuppressWarnings("unchecked")
    Ref<EntityStore>[] velRef = new Ref[16];
    float[] velX = new float[16], velY = new float[16], velZ = new float[16];
    boolean[] velSet = new boolean[16];
    VelocityConfig[] velConfig = new VelocityConfig[16];
    int velCount;

    // ---- damage ----
    @SuppressWarnings("unchecked")
    Ref<EntityStore>[] dmgTarget = new Ref[16];
    @SuppressWarnings("unchecked")
    Ref<EntityStore>[] dmgSource = new Ref[16];
    float[] dmgAmount = new float[16];
    int[] dmgCause = new int[16];
    int[] dmgAbility = new int[16];
    /** Per hit: what the op that queued it attaches to the engine Damage (metadata), or null. */
    @SuppressWarnings("unchecked")
    java.util.function.Consumer<Damage>[] dmgDecorate = new java.util.function.Consumer[16];
    int dmgCount;

    // ---- stats ----
    @SuppressWarnings("unchecked")
    Ref<EntityStore>[] statRef = new Ref[16];
    int[] statIndex = new int[16];
    float[] statDelta = new float[16];
    int statCount;

    // ---- native entity effects ----
    @SuppressWarnings("unchecked")
    Ref<EntityStore>[] fxRef = new Ref[16];
    @SuppressWarnings("unchecked")
    Ref<EntityStore>[] fxSource = new Ref[16];
    int[] fxIndex = new int[16];
    float[] fxSeconds = new float[16];
    int fxCount;

    // ---- status ----
    @SuppressWarnings("unchecked")
    Ref<EntityStore>[] stRef = new Ref[16];
    int[] stId = new int[16];
    int[] stStacks = new int[16];
    long[] stExpire = new long[16];
    long[] stDecay = new long[16];
    int stCount;

    // ---- typed statuses: a value puts it, null takes it off ----
    @SuppressWarnings("unchecked")
    Ref<EntityStore>[] tsRef = new Ref[8];
    StatusType<?>[] tsType = new StatusType[8];
    Status[] tsValue = new Status[8];
    int tsCount;

    // ---- sightings: an effect or status from someone's ability landed on another entity ----
    @SuppressWarnings("unchecked")
    Ref<EntityStore>[] witRef = new Ref[8];
    @SuppressWarnings("unchecked")
    Ref<EntityStore>[] witSource = new Ref[8];
    int[] witAbility = new int[8];
    int witCount;

    // ---- invulnerability windows ----
    @SuppressWarnings("unchecked")
    Ref<EntityStore>[] invRef = new Ref[8];
    long[] invUntil = new long[8];
    int invCount;

    // ---- spawns ----
    SpawnRequest[] spawns = new SpawnRequest[8];
    int spawnCount;

    public void velocity(Ref<EntityStore> ref, float x, float y, float z, boolean set) {
        velocity(ref, x, y, z, set, null);
    }

    /** @param config the resistances the client simulates the push with (a dash); null for a plain shove */
    public void velocity(Ref<EntityStore> ref, float x, float y, float z, boolean set, @Nullable VelocityConfig config)
    {
        if (velCount == velRef.length)
        {
            int n = velCount * 2;
            velRef = Arrays.copyOf(velRef, n);
            velX = Arrays.copyOf(velX, n);
            velY = Arrays.copyOf(velY, n);
            velZ = Arrays.copyOf(velZ, n);
            velSet = Arrays.copyOf(velSet, n);
            velConfig = Arrays.copyOf(velConfig, n);
        }
        int i = velCount++;
        velConfig[i] = config;
        velRef[i] = ref;
        velX[i] = x;
        velY[i] = y;
        velZ[i] = z;
        velSet[i] = set;
    }

    public void damage(Ref<EntityStore> target, Ref<EntityStore> source, float amount, int cause, int ability) {
        damage(target, source, amount, cause, ability, null);
    }

    /**
     * A hit, and what to attach to its engine {@code Damage} before it is invoked ({@code decorate}: metadata a host
     * reads, such as a damage channel or the striking limb). The context is gone by then, so an op captures what
     * it needs in the decorator.
     */
    public void damage(Ref<EntityStore> target, Ref<EntityStore> source, float amount, int cause, int ability,
                       @Nullable java.util.function.Consumer<Damage> decorate)
    {
        if (dmgCount == dmgTarget.length)
        {
            int n = dmgCount * 2;
            dmgTarget = Arrays.copyOf(dmgTarget, n);
            dmgSource = Arrays.copyOf(dmgSource, n);
            dmgAmount = Arrays.copyOf(dmgAmount, n);
            dmgCause = Arrays.copyOf(dmgCause, n);
            dmgAbility = Arrays.copyOf(dmgAbility, n);
            dmgDecorate = Arrays.copyOf(dmgDecorate, n);
        }
        int i = dmgCount++;
        dmgTarget[i] = target;
        dmgSource[i] = source;
        dmgAmount[i] = amount;
        dmgCause[i] = cause;
        dmgAbility[i] = ability;
        dmgDecorate[i] = decorate;
    }

    public void stat(Ref<EntityStore> ref, int index, float delta)
    {
        if (statCount == statRef.length)
        {
            int n = statCount * 2;
            statRef = Arrays.copyOf(statRef, n);
            statIndex = Arrays.copyOf(statIndex, n);
            statDelta = Arrays.copyOf(statDelta, n);
        }
        int i = statCount++;
        statRef[i] = ref;
        statIndex[i] = index;
        statDelta[i] = delta;
    }

    /** An {@link #effect} with this as its seconds takes the effect off instead. */
    public static final float REMOVE_EFFECT = Float.NEGATIVE_INFINITY;

    public void effect(Ref<EntityStore> ref, Ref<EntityStore> source, int index, float seconds)
    {
        if (fxCount == fxRef.length)
        {
            int n = fxCount * 2;
            fxRef = Arrays.copyOf(fxRef, n);
            fxSource = Arrays.copyOf(fxSource, n);
            fxIndex = Arrays.copyOf(fxIndex, n);
            fxSeconds = Arrays.copyOf(fxSeconds, n);
        }
        int i = fxCount++;
        fxRef[i] = ref;
        fxSource[i] = source;
        fxIndex[i] = index;
        fxSeconds[i] = seconds;
    }

    /** @param stacks added stacks; negative removes, {@link Integer#MIN_VALUE} clears */
    public void status(Ref<EntityStore> ref, int id, int stacks, long expireTick) {
        status(ref, id, stacks, expireTick, 0L);
    }

    /** @param decayTicks ticks per stack the status loses from now on; 0 keeps its current decay */
    public void status(Ref<EntityStore> ref, int id, int stacks, long expireTick, long decayTicks)
    {
        if (stCount == stRef.length)
        {
            int n = stCount * 2;
            stRef = Arrays.copyOf(stRef, n);
            stId = Arrays.copyOf(stId, n);
            stStacks = Arrays.copyOf(stStacks, n);
            stExpire = Arrays.copyOf(stExpire, n);
            stDecay = Arrays.copyOf(stDecay, n);
        }
        int i = stCount++;
        stRef[i] = ref;
        stId[i] = id;
        stStacks[i] = stacks;
        stExpire[i] = expireTick;
        stDecay[i] = decayTicks;
    }

    /** Puts a typed status on {@code ref}; {@link Status#replacing} decides what an existing one becomes. */
    public void putStatus(Ref<EntityStore> ref, StatusType<?> type, Status value) {
        typed(ref, type, value);
    }

    public void removeStatus(Ref<EntityStore> ref, StatusType<?> type) {
        typed(ref, type, null);
    }

    private void typed(Ref<EntityStore> ref, StatusType<?> type, @Nullable Status value)
    {
        if (tsCount == tsRef.length)
        {
            int n = tsCount * 2;
            tsRef = Arrays.copyOf(tsRef, n);
            tsType = Arrays.copyOf(tsType, n);
            tsValue = Arrays.copyOf(tsValue, n);
        }
        tsRef[tsCount] = ref;
        tsType[tsCount] = type;
        tsValue[tsCount] = value;
        tsCount++;
    }

    /**
     * Records that {@code ref} was on the receiving end of {@code ability}, cast by {@code source}.
     * Damage records itself (only a hit that landed counts); effect and status ops call this.
     */
    public void witness(Ref<EntityStore> ref, @Nullable Ref<EntityStore> source, int ability)
    {
        if (ability < 0 || ref == null || ref == source) return;
        if (witCount == witRef.length)
        {
            int n = witCount * 2;
            witRef = Arrays.copyOf(witRef, n);
            witSource = Arrays.copyOf(witSource, n);
            witAbility = Arrays.copyOf(witAbility, n);
        }
        witRef[witCount] = ref;
        witSource[witCount] = source;
        witAbility[witCount] = ability;
        witCount++;
    }

    /** Makes an entity invulnerable until {@code untilTick} (the engine's own marker; a longer window wins). */
    public void invulnerable(Ref<EntityStore> ref, long untilTick)
    {
        if (invCount == invRef.length)
        {
            invRef = Arrays.copyOf(invRef, invCount * 2);
            invUntil = Arrays.copyOf(invUntil, invCount * 2);
        }
        invRef[invCount] = ref;
        invUntil[invCount] = untilTick;
        invCount++;
    }

    /** A pooled request the caller fills in. Valid until the next flush. */
    public SpawnRequest spawn()
    {
        if (spawnCount == spawns.length) spawns = Arrays.copyOf(spawns, spawnCount * 2);
        SpawnRequest r = spawns[spawnCount];
        if (r == null) spawns[spawnCount] = r = new SpawnRequest();
        spawnCount++;
        r.reset();
        return r;
    }

    // ---- deferred writes: rarer world changes an op queues whole (a teleport, a pull lease, an attribute) ----
    /** A world write applied by the flush right after velocity, with the store. */
    @FunctionalInterface
    public interface Write
    {
        void apply(com.hypixel.hytale.component.Store<EntityStore> store);
    }

    final java.util.ArrayList<Write> writes = new java.util.ArrayList<>();

    /** Queues {@code w} for the flush; it reads the world when it runs, so capture anything the op saw now. */
    public void later(Write w) {
        writes.add(w);
    }

    public boolean isEmpty() {
        return velCount == 0 && dmgCount == 0 && statCount == 0 && fxCount == 0 && stCount == 0 && tsCount == 0 && spawnCount == 0 && invCount == 0 && writes.isEmpty() && witCount == 0 && seizes.isEmpty();
    }

    // ---- seizes: an owned entity taken into another cast (rare, so a plain list) ----
    /**
     * {@code entity} leaves its cast and owner for {@code owner}'s cast {@code token}: it answers that
     * cast's dispel, counts toward its OnSettled, credits {@code abilityIndex}, and joins roster
     * {@code group} (0 = keep its own). {@code become} and {@code state} (-1 = keep) re-point what it runs next.
     */
    public record Seize(Ref<EntityStore> entity, Ref<EntityStore> owner, @Nullable CastToken token, boolean joined, int castId, int abilityIndex, int level,
                        int group, int become, @Nullable String state) {}

    final java.util.ArrayList<Seize> seizes = new java.util.ArrayList<>();

    public void seize(Seize s) {
        seizes.add(s);
    }

    void clearRefs()
    {
        Arrays.fill(velRef, 0, velCount, null);
        Arrays.fill(velConfig, 0, velCount, null);
        Arrays.fill(invRef, 0, invCount, null);
        Arrays.fill(dmgTarget, 0, dmgCount, null);
        Arrays.fill(dmgSource, 0, dmgCount, null);
        Arrays.fill(dmgDecorate, 0, dmgCount, null);
        Arrays.fill(statRef, 0, statCount, null);
        Arrays.fill(fxRef, 0, fxCount, null);
        Arrays.fill(fxSource, 0, fxCount, null);
        Arrays.fill(stRef, 0, stCount, null);
        Arrays.fill(tsRef, 0, tsCount, null);
        Arrays.fill(tsType, 0, tsCount, null);
        Arrays.fill(tsValue, 0, tsCount, null);
        Arrays.fill(witRef, 0, witCount, null);
        Arrays.fill(witSource, 0, witCount, null);
        for (int i = 0; i < spawnCount; i++) spawns[i].reset();
        seizes.clear();
        writes.clear();
        velCount = dmgCount = statCount = fxCount = stCount = tsCount = spawnCount = invCount = witCount = 0;
    }

    /** Everything a spawn needs, snapshotted at the moment the op ran. */
    public static final class SpawnRequest
    {
        public int entityIndex = -1;
        public Ref<EntityStore> owner;
        public double x, y, z;
        public float yaw, pitch;
        public int abilityIndex = -1;
        public int moveIndex = -1;
        public int level = 1;
        public int castId;
        /** The cast the entity joins (its dispel and its OnSettled count), or null outside one. */
        public CastToken token;
        /** Whether this request holds a join of {@link #token} (handed to the entity, or given back by the flush). */
        public boolean joined;
        public float charge, chargeTime, chargeRatio;
        /** Entity params, already evaluated in the caster's scope. Becomes the entity's own array. */
        public float[] params;
        /** Named ref slot on the ability instance to store the new entity in, or -1. */
        public int refSlot = -1;
        public int instanceSlot = -1;
        /** Roster group (interned) and how many of it the owner may have; 0 = no cap. */
        public int group;
        public int cap = 1;
        public boolean failAtCap;
        /** The state it is born in, or null for its DefaultState. */
        @Nullable
        public String state;

        void reset()
        {
            entityIndex = -1;
            owner = null;
            token = null;
            joined = false;
            params = null;
            refSlot = -1;
            instanceSlot = -1;
            abilityIndex = -1;
            cap = 1;
            failAtCap = false;
            moveIndex = -1;
            state = null;
        }
    }
}
