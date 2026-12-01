package me.antir.abilityframework.builtin.ability.components.constructEntities;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityCast;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityRefs;
import me.antir.abilityframework.builtin.ability.data.constructEntity.Carry;
import me.antir.abilityframework.builtin.ability.data.registry.ConstructEntityRegistry;
import me.antir.abilityframework.builtin.ability.data.constructEntity.EndReason;
import me.antir.abilityframework.builtin.ability.data.constructEntity.OwnerEnd;
import me.antir.abilityframework.builtin.ability.data.keys.ChargeGroups;
import me.antir.abilityframework.builtin.ability.data.keys.DataKey;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.UUID;

/**
 * An entity an ability spawned and still has a relationship with (beam, projectile, summon), with
 * its own lifetime, pulses and payoff rather than borrowing the caster's.
 *
 * <ul>
 * <li>Carried data: entity-scoped keys handed over by the owner at spawn and handed back on removal
 *     with whatever accumulated ({@link #carriedKeys}).</li>
 * <li>The owner is persisted by UUID; a restored construct waits for the owner to reappear and only
 *     despawns for a lost owner once one has been seen ({@link #hasLostOwner}).</li>
 * <li>Identifying ids (def, group, charge group, carried keys) persist by name.</li>
 * </ul>
 */
public final class ConstructEntity implements Component<EntityStore>
{
    private static final int[] NO_IDS = new int[0];
    private static final byte[] NO_POLICY = new byte[0];
    private static final String[] NO_NAMES = new String[0];
    private static final float[] NO_PARAMS = new float[0];
    private static final long[] NO_DEADLINES = new long[0];
    private static final int[] NO_ROW_TICKS = new int[0];

    public static final BuilderCodec<ConstructEntity> CODEC;

    /** Carried data is handed back here. Null after a restore until {@link #relinkOwner} finds it. */
    public Ref<EntityStore> owner;

    /** The persisted half of the owner relationship. */
    @Nullable
    public UUID ownerUuid;

    /** Whether a live owner has been seen since this entity loaded; separates "died" from "offline". */
    public transient boolean ownerSeen;
    /** The owning cast's id, so an ended-and-restarted cast does not reclaim a stale construct. */
    public int ownerCastId;

    public byte onOwnerEnd = OwnerEnd.DESPAWN;

    /** Absolute tick this construct lapses on; {@link Long#MAX_VALUE} = no lifetime of its own. */
    public long expiryTick = Long.MAX_VALUE;

    /** Wall-clock mirror of {@link #expiryTick}, so a lifetime survives a restart (tick counters reset). */
    public long expiryMs;

    /** Seconds left as restored from disk, before a tick existed to turn them into a deadline. */
    private float pendingSeconds;
    public long nextPulseTick = Long.MAX_VALUE;
    public int pulseTicks;

    /**
     * When each independently-timed row is next due, parallel to the definition's {@code pulses()}.
     * Transient: rebuilt from the saved params on the first tick after a load.
     */
    public transient long[] nextRowTick = NO_DEADLINES;

    /** Each row's interval in ticks, parallel to {@link #nextRowTick}. */
    public transient int[] rowTicks = NO_ROW_TICKS;

    /**
     * The cast every beat runs on, kept so its {@code QueryResult} buffers are reused across beats
     * instead of regrown. Transient; rebuilt lazily.
     */
    public transient AbilityCast pulseCast;

    /** Interned definition id; what {@code Construct.#Blue_Orb} tests and how an owner finds it. */
    public int def;

    /** Interned group name, or 0. What a spawn cap counts within. */
    public int group;

    /** Which of the definition's states this construct is in. */
    public byte state;

    /** Zero until its first tick, which is when its own list runs. See {@code Spawn}. */
    public long spawnTick;

    /** The spawner's level as of the spawn; stamped because the owner may be gone or have levelled. */
    public int level = 1;

    /**
     * The ability that spawned this (root of any nesting chain); {@link AbilityKey#NONE} when none. What
     * its kills and hits pay experience into, since its own programs compile under the construct's id.
     */
    public AbilityKey sourceAbility = AbilityKey.NONE;

    /** The definition's params as stamped at spawn, with spawner overrides; read by index from compiled terms. */
    public float[] params = NO_PARAMS;

    /** Set when removal is already accounted for, so a hand-back cannot run twice. */
    public boolean handedBack;

    /** Set once the end handlers have run, so no path can pay a construct out twice. */
    public boolean ended;

    /** Set the first tick its structure finished writing, so {@code OnBuilt} pays out once. */
    public boolean built;

    /**
     * Bodies this construct already acted on and until when; what a query's {@code Once} uses. Kept
     * on the construct rather than as marks on victims (compare {@code ProjectileHitExclusions}).
     * Transient: refs mean nothing after a restart.
     */
    public transient Strikes strikes;

    // ======================== CARRIED DATA ========================
    /**
     * Charge ladder this construct builds into and reads, or -1. Stamped from the spawner so a handed-over
     * charge is legible inside it (its own programs compile under {@code "Construct/<id>"}). See
     * {@code ChargeGroups.resolve}.
     */
    public int chargeGroup = -1;

    /** Keys handed over at spawn. Parallel to {@link #returnPolicy} and {@link #ownerLostPolicy}. */
    public int[] carriedKeys = NO_IDS;
    public byte[] returnPolicy = NO_POLICY;
    public byte[] ownerLostPolicy = NO_POLICY;

    /** Decode landing zone; carried keys persist by name. */
    private String[] decodedCarried = NO_NAMES;

    public static ComponentType<EntityStore, ConstructEntity> getComponentType() {
        return AbilityModule.get().getConstructEntityType();
    }

    public boolean hasCarriedData() {
        return this.carriedKeys.length > 0;
    }

    /** A stamped number, or {@code fallback} when this construct predates the slot. */
    public float param(int slot, float fallback) {
        return slot >= 0 && slot < this.params.length ? this.params[slot] : fallback;
    }

    /** Arms the lifetime from now. Zero or less means it never lapses on its own. */
    public void live(float seconds, long tick, int tps)
    {
        this.pendingSeconds = 0.0f;
        if (seconds <= 0.0f)
        {
            this.expiryTick = Long.MAX_VALUE;
            this.expiryMs = 0L;
            return;
        }
        this.expiryTick = tick + Math.max(1L, (long) Math.ceil(seconds * Math.max(1, tps)));
        this.expiryMs = System.currentTimeMillis() + (long) (seconds * 1000.0f);
    }

    /** From the tick deadline; {@link Float#POSITIVE_INFINITY} when it never lapses. */
    public float secondsLeft(long tick, int tps)
    {
        if (this.expiryTick == Long.MAX_VALUE) return Float.POSITIVE_INFINITY;
        return Math.max(0L, this.expiryTick - tick) / (float) Math.max(1, tps);
    }

    /**
     * Adds to the remaining lifetime rather than restarting it (so feeding cannot reset forever).
     * <ul>
     * <li>A construct with no lifetime is left alone.</li>
     * <li>{@code cap} bounds the result, never removes what is already there.</li>
     * <li>Going to zero or below expires it this tick; {@link #live}(0) would make it immortal.</li>
     * </ul>
     */
    public void extend(float seconds, float cap, long tick, int tps)
    {
        if (this.expiryTick == Long.MAX_VALUE) return;

        float left = secondsLeft(tick, tps);
        float target = left + seconds;
        if (cap > 0.0f && target > cap) target = Math.max(left, cap);

        if (target <= 0.0f)
        {
            this.pendingSeconds = 0.0f;
            this.expiryTick = tick;
            this.expiryMs = System.currentTimeMillis();
            return;
        }
        live(target, tick, tps);
    }

    /** Turns restored seconds into a tick deadline on the first tick; decode has no world tick. */
    public void restoreLifetime(long tick, int tps)
    {
        if (this.pendingSeconds <= 0.0f) return;
        live(this.pendingSeconds, tick, tps);
    }

    public boolean isOwnerLive() {
        return this.owner != null && this.owner.isValid();
    }

    /** Only true once an owner has been seen, so a freshly restored construct is not read as orphaned. */
    public boolean hasLostOwner() {
        return this.ownerSeen && !isOwnerLive();
    }

    /**
     * Finds the owner again by UUID. Called from the tick (decode has no store); a miss just means
     * the owner is offline.
     *
     * @return whether an owner is live afterwards
     */
    public boolean relinkOwner(EntityStore store)
    {
        if (isOwnerLive())
        {
            this.ownerSeen = true;
            return true;
        }
        if (this.ownerUuid == null) return false;

        Ref<EntityStore> found = store.getRefFromUUID(this.ownerUuid);
        if (found == null || !found.isValid()) return false;

        this.owner = found;
        this.ownerSeen = true;
        return true;
    }

    /** {@link OwnerEnd#EXPIRE} rewrites the owner's end reason to {@link EndReason#EXPIRED}. */
    public byte reasonForOwnerEnd(byte castReason) {
        return this.onOwnerEnd == OwnerEnd.EXPIRE ? EndReason.EXPIRED : castReason;
    }

    // ======================== STRIKES ========================
    public boolean hasStruck(Ref<EntityStore> target, int key, long tick) {
        return this.strikes != null && this.strikes.has(target, key, tick);
    }

    /** Records a body as struck until {@code tick + ticks}. Allocates the ring on first use. */
    public void strike(Ref<EntityStore> target, int key, long tick, int ticks)
    {
        if (this.strikes == null) this.strikes = new Strikes();
        this.strikes.add(target, key, tick, ticks);
    }

    /**
     * A construct's short memory of what it has hit: parallel arrays and a linear scan over a handful
     * of bodies. Expired entries are dropped on the next write, not swept.
     */
    public static final class Strikes
    {
        private static final int INITIAL = 4;

        private Ref<EntityStore>[] refs;
        private long[] until;
        private int[] keys;
        private int size;

        @SuppressWarnings("unchecked")
        public Strikes()
        {
            this.refs = new Ref[INITIAL];
            this.until = new long[INITIAL];
            this.keys = new int[INITIAL];
        }

        public boolean has(Ref<EntityStore> target, int key, long tick)
        {
            for (int i = 0; i < this.size; i++)
            {
                if (this.keys[i] == key && this.until[i] > tick && target.equals(this.refs[i])) return true;
            }
            return false;
        }

        /** Extends an existing entry's window rather than adding a second one. */
        public void add(Ref<EntityStore> target, int key, long tick, int ticks)
        {
            long deadline = tick + Math.max(1, ticks);
            compact(tick);

            for (int i = 0; i < this.size; i++)
            {
                if (this.keys[i] == key && target.equals(this.refs[i]))
                {
                    this.until[i] = Math.max(this.until[i], deadline);
                    return;
                }
            }

            if (this.size == this.refs.length) grow();
            this.refs[this.size] = target;
            this.until[this.size] = deadline;
            this.keys[this.size] = key;
            this.size++;
        }

        /** Drops expired or dead entries, swapping the tail down. */
        private void compact(long tick)
        {
            for (int i = this.size - 1; i >= 0; i--)
            {
                if (this.until[i] > tick && this.refs[i] != null && this.refs[i].isValid()) continue;

                this.size--;
                this.refs[i] = this.refs[this.size];
                this.until[i] = this.until[this.size];
                this.keys[i] = this.keys[this.size];
                this.refs[this.size] = null;
            }
        }

        private void grow()
        {
            int capacity = this.refs.length * 2;
            this.refs = Arrays.copyOf(this.refs, capacity);
            this.until = Arrays.copyOf(this.until, capacity);
            this.keys = Arrays.copyOf(this.keys, capacity);
        }
    }

    // ======================== PERSISTENCE ========================
    public String[] savedCarried()
    {
        String[] out = new String[this.carriedKeys.length];
        for (int i = 0; i < this.carriedKeys.length; i++)
        {
            DataKey key = AbilityVocabulary.key(this.carriedKeys[i]);
            out[i] = key != null ? key.name() : "";
        }
        return out;
    }

    public void setSavedCarried(String[] value)
    {
        this.decodedCarried = value != null ? value : NO_NAMES;
    }

    @Nullable
    public String savedChargeGroup()
    {
        if (this.chargeGroup < 0) return null;

        String name = ChargeGroups.name(this.chargeGroup);
        return name.isEmpty() ? null : name;
    }

    public void setSavedChargeGroup(@Nullable String value)
    {
        // Interned, not looked up: the group's ability may not have compiled yet this session.
        this.chargeGroup = value == null || value.isEmpty() ? -1 : ChargeGroups.intern(value);
    }

    // Policies are bytes in memory and ints on disk because Codec.BYTE_ARRAY is deprecated.
    public int[] savedReturnPolicy() {
        return widen(this.returnPolicy);
    }

    public void setSavedReturnPolicy(int[] value)
    {
        this.returnPolicy = narrow(value);
    }

    public int[] savedOwnerLostPolicy() {
        return widen(this.ownerLostPolicy);
    }

    public void setSavedOwnerLostPolicy(int[] value)
    {
        this.ownerLostPolicy = narrow(value);
    }

    private static int[] widen(byte[] source)
    {
        int[] out = new int[source.length];
        for (int i = 0; i < source.length; i++)
            out[i] = source[i];
        return out;
    }

    private static byte[] narrow(int[] source)
    {
        if (source == null || source.length == 0) return NO_POLICY;
        byte[] out = new byte[source.length];
        for (int i = 0; i < source.length; i++)
            out[i] = (byte) source[i];
        return out;
    }

    /** Re-interns carried key names, dropping unknown ones together with their policies. */
    public void resolveDecoded()
    {
        if (this.decodedCarried.length == 0) return;

        int[] ids = new int[this.decodedCarried.length];
        byte[] returns = new byte[this.decodedCarried.length];
        byte[] lost = new byte[this.decodedCarried.length];
        int kept = 0;

        for (int i = 0; i < this.decodedCarried.length; i++)
        {
            DataKey key = AbilityVocabulary.key(this.decodedCarried[i]);
            if (key == null) continue;
            ids[kept] = key.id();
            returns[kept] = i < this.returnPolicy.length ? this.returnPolicy[i] : Carry.RETURN_SUM;
            lost[kept] = i < this.ownerLostPolicy.length ? this.ownerLostPolicy[i] : Carry.LOST_HOLD;
            kept++;
        }

        this.carriedKeys = Arrays.copyOf(ids, kept);
        this.returnPolicy = Arrays.copyOf(returns, kept);
        this.ownerLostPolicy = Arrays.copyOf(lost, kept);
        this.decodedCarried = NO_NAMES;
    }

    @Override
    public Component<EntityStore> clone()
    {
        ConstructEntity copy = new ConstructEntity();
        copy.owner = this.owner;
        // The save path clones before encoding, so persisted fields must be copied.
        copy.ownerUuid = this.ownerUuid;
        copy.ownerCastId = this.ownerCastId;
        copy.onOwnerEnd = this.onOwnerEnd;
        copy.expiryTick = this.expiryTick;
        copy.nextPulseTick = this.nextPulseTick;
        copy.pulseTicks = this.pulseTicks;
        copy.def = this.def;
        copy.group = this.group;
        copy.state = this.state;
        copy.spawnTick = this.spawnTick;
        copy.level = this.level;
        copy.sourceAbility = this.sourceAbility;
        copy.params = this.params.length == 0 ? NO_PARAMS : this.params.clone();
        copy.expiryMs = this.expiryMs;
        copy.handedBack = this.handedBack;
        copy.ended = this.ended;
        copy.built = this.built;
        copy.chargeGroup = this.chargeGroup;
        copy.carriedKeys = this.carriedKeys.clone();
        copy.returnPolicy = this.returnPolicy.clone();
        copy.ownerLostPolicy = this.ownerLostPolicy.clone();
        return copy;
    }

    // ======================== NAMED PERSISTENCE ========================
    private String savedDef() {
        return ConstructEntityRegistry.NAMES.name(this.def);
    }

    private void setSavedDef(@Nullable String value) {
        this.def = value == null || value.isEmpty() ? 0 : ConstructEntityRegistry.NAMES.intern(value);
    }

    private String savedGroup() {
        return this.group == 0 ? null : AbilityRefs.KEYS.name(this.group);
    }

    private void setSavedGroup(@Nullable String value) {
        this.group = value == null || value.isEmpty() ? 0 : AbilityRefs.KEYS.intern(value);
    }

    /** Positional: only meaningful against the saved definition, and must be dropped if its param count changed. */
    private float[] savedParams() {
        return this.params.length == 0 ? null : this.params;
    }

    private void setSavedParams(@Nullable float[] value) {
        this.params = value != null ? value : NO_PARAMS;
    }

    /** Null for a construct that does not lapse on its own. */
    private Float savedLifeSeconds()
    {
        if (this.expiryMs <= 0L) return null;
        float left = (this.expiryMs - System.currentTimeMillis()) / 1000.0f;
        return left > 0.0f ? left : 0.001f;
    }

    private void setSavedLifeSeconds(@Nullable Float value) {
        this.pendingSeconds = value != null ? Math.max(0.0f, value) : 0.0f;
    }

    static
    {
        CODEC = BuilderCodec.builder(ConstructEntity.class, ConstructEntity::new)
                        .append(new KeyedCodec<>("Owner", Codec.STRING),
                            (c, v) -> c.ownerUuid = v == null || v.isEmpty() ? null : UUID.fromString(v),
                            c -> c.ownerUuid == null ? null : c.ownerUuid.toString())
                        .documentation("The owner's UUID — the only half of the relationship that survives a restart.").add()
                        .append(new KeyedCodec<>("Def", Codec.STRING), ConstructEntity::setSavedDef, ConstructEntity::savedDef)
                        .documentation("Which construct definition this is, by name.").add()
                        .append(new KeyedCodec<>("Group", Codec.STRING), ConstructEntity::setSavedGroup, ConstructEntity::savedGroup)
                        .documentation("The spawn group a cap counts this within; omitted when it belongs to none.").add()
                        .<Integer>append(new KeyedCodec<>("State", Codec.INTEGER),
                            (c, v) -> c.state = v != null ? v.byteValue() : 0, c -> c.state == 0 ? null : (int) c.state)
                        .documentation("Which of the definition's states it is in; omitted for the default.").add()
                        .<Integer>append(new KeyedCodec<>("Level", Codec.INTEGER),
                            (c, v) -> c.level = v != null ? Math.max(1, v) : 1, c -> c.level == 1 ? null : c.level)
                        .documentation("The level its behaviour casts at — the spawner's, as of the spawn.").add()
                        .append(new KeyedCodec<>("From", Codec.STRING),
                            (c, v) -> c.sourceAbility = AbilityKey.of(v), c -> c.sourceAbility.isNone() ? null : c.sourceAbility.name())
                        .documentation("The ability that spawned it, by name; what its kills and hits pay experience into.").add()
                        .append(new KeyedCodec<>("Params", Codec.FLOAT_ARRAY), ConstructEntity::setSavedParams, ConstructEntity::savedParams)
                        .documentation("The numbers it was stamped with at spawn, in the definition's declaration order.").add()
                        .append(new KeyedCodec<>("Life", Codec.FLOAT), ConstructEntity::setSavedLifeSeconds, ConstructEntity::savedLifeSeconds)
                        .documentation("Seconds of lifetime left; the world being shut down counts against it.").add()
                        .append(new KeyedCodec<>("ChargeGroup", Codec.STRING),
                            ConstructEntity::setSavedChargeGroup, ConstructEntity::savedChargeGroup)
                        .documentation("Which charge ladder it builds into, by name — its spawner's, as of the spawn.").add()
                        .append(new KeyedCodec<>("Carried", Codec.STRING_ARRAY), ConstructEntity::setSavedCarried, ConstructEntity::savedCarried).add()
                        .append(new KeyedCodec<>("Return", Codec.INT_ARRAY), ConstructEntity::setSavedReturnPolicy, ConstructEntity::savedReturnPolicy).add()
                        .append(new KeyedCodec<>("OwnerLost", Codec.INT_ARRAY), ConstructEntity::setSavedOwnerLostPolicy, ConstructEntity::savedOwnerLostPolicy).add()
                        .afterDecode(ConstructEntity::resolveDecoded)
                        .build();
    }
}
