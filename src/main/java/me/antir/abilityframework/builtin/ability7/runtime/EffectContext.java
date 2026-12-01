package me.antir.abilityframework.builtin.ability7.runtime;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.math.vector.Vector3dUtil;
import com.hypixel.hytale.protocol.MovementStates;
import com.hypixel.hytale.protocol.MovementDirection;
import com.hypixel.hytale.server.core.entity.effect.EffectControllerComponent;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.movement.MovementStatesComponent;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.DeathComponent;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatValue;
import com.hypixel.hytale.server.core.modules.entitystats.asset.DefaultEntityStatTypes;
import com.hypixel.hytale.server.core.modules.physics.component.Velocity;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.components.NPCComponent;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.compile.CompiledAbility;
import me.antir.abilityframework.builtin.ability7.compile.CompiledEntity;
import me.antir.abilityframework.builtin.ability7.compile.CompiledMove;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.component.CastState;
import me.antir.abilityframework.builtin.ability7.component.Owned;
import me.antir.abilityframework.builtin.ability7.component.OwnedRoster;
import me.antir.abilityframework.builtin.ability7.core.status.Statuses;
import me.antir.abilityframework.builtin.ability7.core.Ability7Config;
import me.antir.abilityframework.builtin.ability7.core.Symbols;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.ExprEnv;
import me.antir.abilityframework.builtin.ability7.expr.Symbol;
import org.joml.Vector3d;

import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * Everything a hook run needs (D3): who, which baked params, the cast frame, the target buffers, the
 * expression stack and the sinks. Pooled per world ({@link A7World#acquire}); never allocated per
 * cast or per tick.
 *
 * <p>Two frames: a <b>cast frame</b> (self = owner = caster, params and vars are the ability
 * instance's) and an <b>entity frame</b> (self = the owned entity, owner = its caster, params and vars
 * are the entity's own).
 */
public final class EffectContext implements ExprEnv
{
    final A7World world;
    private final float[] stack = new float[Expr.STACK_SIZE];

    public Store<EntityStore> store;
    public ComponentAccessor<EntityStore> access;
    public long now;
    public int tps = 30;

    public Ref<EntityStore> caster;
    public Ref<EntityStore> self;
    public Ref<EntityStore> owner;
    @Nullable
    public Ref<EntityStore> target;

    @Nullable
    public AbilitySet set;
    @Nullable
    public AbilitySet.Instance instance;
    public int slot = -1;
    @Nullable
    public CompiledAbility ability;
    @Nullable
    public CompiledMove move;
    public int lane = -1;
    @Nullable
    public CastState.Lane castLane;
    @Nullable
    public Owned owned;
    @Nullable
    public CompiledEntity entity;

    public float[] params = new float[0];
    public float[] vars = new float[0];
    public int level = 1;
    public int abilityIndex = -1;
    public int castId;
    /** The running cast's token (a cast frame's lane, an entity's own), so spawns join the same cast; null outside one. */
    @Nullable
    public CastToken token;
    public float charge, chargeTime, chargeProgress, chargeRatio, chain;
    public long beginTick;
    /** Set by {@code End} and {@code Stop}: the rest of the running hook is skipped, every later block included. */
    public boolean halted;
    /** The block cursor ({@code AimBlock}): a cell an anchor of {@code "Block"} names; kept for the rest of the hook. */
    public boolean hasBlock;
    public int blockX, blockY, blockZ;
    /** The hit a defence hook answers ({@code Hit.Amount}, {@code Hit.Removed}, {@code Hit.Timing}, {@code Hit.Angle}). */
    private final float[] hit = new float[Symbol.HIT_COUNT];

    // ---- targets ----
    @SuppressWarnings("unchecked")
    private Ref<EntityStore>[] targets = new Ref[16];
    private int targetCount;
    @SuppressWarnings("unchecked")
    private Ref<EntityStore>[][] saved = new Ref[8][];
    private int[] savedCount = new int[8];
    @SuppressWarnings("unchecked")
    private Ref<EntityStore>[] seed = new Ref[8];
    private int seedCount;

    private long rng;
    /** Yaw and pitch of the last successful {@link #facing} call. */
    public float lastYaw, lastPitch;
    private final Vector3d scratch = new Vector3d();

    EffectContext(A7World world) {
        this.world = world;
    }

    // ======================== FRAMES ========================
    private void bind(Store<EntityStore> store, ComponentAccessor<EntityStore> access)
    {
        this.store = store;
        this.access = access;
        this.now = store.getExternalData().getWorld().getTick();
        this.tps = Math.max(1, store.getExternalData().getWorld().getTps());
    }

    /** A cast frame on an ability instance. {@code lane} may be null for hooks run outside a cast. */
    public EffectContext castFrame(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> caster,
                                   AbilitySet set, int slot, @Nullable CompiledMove move, @Nullable CastState.Lane lane, int laneIndex)
    {
        bind(store, access);
        AbilitySet.Instance inst = set.get(slot);
        this.caster = this.self = this.owner = caster;
        this.set = set;
        this.instance = inst;
        this.slot = slot;
        this.ability = inst.resolved;
        this.move = move;
        this.castLane = lane;
        this.lane = laneIndex;
        this.params = inst.params;
        this.vars = inst.vars;
        this.level = inst.level;
        this.abilityIndex = inst.abilityIndex;
        if (lane != null)
        {
            this.castId = lane.castId;
            this.token = lane.token;
            this.beginTick = lane.startTick;
            this.charge = lane.charge;
            this.chargeTime = lane.chargeTime;
            this.chargeRatio = lane.chargeRatio;
            this.chain = Math.max(0, lane.chainStep);
            if (lane.phase == CastState.CHARGE) liveCharge(lane);
        }
        seed();
        return this;
    }

    /** While still charging, Charge reads the live ladder instead of the release snapshot. */
    private void liveCharge(CastState.Lane lane)
    {
        CompiledMove m = move;
        this.charge = lane.stage;
        this.chargeTime = (now - lane.startTick) / (float) tps;
        if (m == null || m.stages.length == 0) return;
        this.chargeRatio = Math.min(1f, lane.stage / (float) m.stages.length);
        long span = lane.nextStageTick == Long.MAX_VALUE ? 0 : lane.nextStageTick - lane.stageStartTick;
        this.chargeProgress = span <= 0 ? 1f : Math.min(1f, (now - lane.stageStartTick) / (float) span);
    }

    /** An entity frame on an owned entity. */
    public EffectContext entityFrame(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> entityRef, Owned owned)
    {
        bind(store, access);
        this.self = entityRef;
        this.owner = this.caster = owned.ownerRef != null ? owned.ownerRef : entityRef;
        this.owned = owned;
        this.entity = owned.def;
        this.params = owned.params;
        this.vars = owned.vars;
        this.level = owned.level;
        this.abilityIndex = owned.abilityIndex;
        this.castId = owned.castId;
        this.token = owned.token;
        this.charge = owned.charge;
        this.chargeTime = owned.chargeTime;
        this.chargeRatio = owned.chargeRatio;
        this.beginTick = owned.birthTick;
        AbilitySet s = owned.ownerRef != null && owned.ownerRef.isValid() ? access.getComponent(owned.ownerRef, Ability7.abilitySetType()) : null;
        this.set = s;
        this.slot = s != null ? s.slotOf(owned.abilityIndex) : -1;
        this.instance = slot >= 0 ? s.get(slot) : null;
        this.ability = instance != null ? instance.resolved : null;
        seed();
        return this;
    }

    /** A bare frame for flush work (no params, no vars). */
    public EffectContext bareFrame(Store<EntityStore> store, ComponentAccessor<EntityStore> access, Ref<EntityStore> who)
    {
        bind(store, access);
        this.caster = this.self = this.owner = who;
        seed();
        return this;
    }

    private void seed() {
        rng = (now * 0x9E3779B97F4A7C15L) ^ ((long) castId << 32) ^ (self != null ? self.getIndex() : 0) ^ 0xD1B54A32D192ED03L;
    }

    void clear()
    {
        store = null;
        access = null;
        caster = self = owner = target = null;
        set = null;
        instance = null;
        ability = null;
        move = null;
        castLane = null;
        owned = null;
        entity = null;
        params = vars = EMPTY;
        slot = lane = abilityIndex = -1;
        castId = 0;
        token = null;
        charge = chargeTime = chargeProgress = chargeRatio = chain = 0f;
        halted = false;
        hasBlock = false;
        Arrays.fill(hit, 0f);
        Arrays.fill(targets, 0, targetCount, null);
        targetCount = 0;
        for (int i = 0; i < saved.length; i++)
        {
            if (saved[i] != null) Arrays.fill(saved[i], 0, savedCount[i], null);
            savedCount[i] = 0;
        }
    }

    private static final float[] EMPTY = new float[0];

    public A7World world() {
        return world;
    }

    public Sinks sinks() {
        return world.sinks;
    }

    /** Sets what a defence hook reads as {@code Hit.*}. */
    public void hit(float amount, float removed, float timing, float angle)
    {
        hit[Symbol.HIT_AMOUNT] = amount;
        hit[Symbol.HIT_REMOVED] = removed;
        hit[Symbol.HIT_TIMING] = timing;
        hit[Symbol.HIT_ANGLE] = angle;
    }

    // ======================== TARGET BUFFERS ========================
    void beginHook()
    {
        hasBlock = false;
        for (int i = 0; i < saved.length; i++) savedCount[i] = 0;
    }

    void seedTargets()
    {
        if (seed.length < targetCount) seed = Arrays.copyOf(seed, targetCount);
        System.arraycopy(targets, 0, seed, 0, targetCount);
        seedCount = targetCount;
    }

    void clearSeed()
    {
        Arrays.fill(seed, 0, seedCount, null);
        seedCount = 0;
    }

    void beginBlock(int blockIndex, int reuse)
    {
        Arrays.fill(targets, 0, targetCount, null);
        targetCount = 0;
        target = null;
        if (reuse < 0) for (int i = 0; i < seedCount; i++) addTarget(seed[i]);
        if (reuse < 0 || reuse >= saved.length || saved[reuse] == null) return;
        for (int i = 0; i < savedCount[reuse]; i++) addTarget(saved[reuse][i]);
    }

    void endBlock(int blockIndex)
    {
        if (blockIndex >= saved.length)
        {
            saved = Arrays.copyOf(saved, blockIndex + 4);
            savedCount = Arrays.copyOf(savedCount, blockIndex + 4);
        }
        Ref<EntityStore>[] buf = saved[blockIndex];
        if (buf == null || buf.length < targetCount)
        {
            @SuppressWarnings("unchecked")
            Ref<EntityStore>[] grown = new Ref[Math.max(8, targetCount)];
            saved[blockIndex] = buf = grown;
        }
        System.arraycopy(targets, 0, buf, 0, targetCount);
        savedCount[blockIndex] = targetCount;
    }

    public int targetCount() {
        return targetCount;
    }

    public Ref<EntityStore> targetAt(int i) {
        return targets[i];
    }

    public void clearTargets()
    {
        Arrays.fill(targets, 0, targetCount, null);
        targetCount = 0;
    }

    public void addTarget(Ref<EntityStore> ref)
    {
        if (ref == null || !ref.isValid()) return;
        for (int i = 0; i < targetCount; i++)
        {
            if (OwnedRoster.same(targets[i], ref)) return;
        }
        if (targetCount == targets.length) targets = Arrays.copyOf(targets, targetCount * 2);
        targets[targetCount++] = ref;
    }

    /** Writes slot {@code i} (an in-place filter's compaction: keep at {@code w++}, then {@link #limitTargets}). */
    public void keepTarget(int i, Ref<EntityStore> ref) {
        targets[i] = ref;
    }

    /** Keeps the first {@code limit} targets. */
    public void limitTargets(int limit)
    {
        if (limit < 0 || limit >= targetCount) return;
        Arrays.fill(targets, limit, targetCount, null);
        targetCount = limit;
    }

    /** Removes targets for which {@code filter} is false. */
    public void filterTargets(Expr filter)
    {
        int w = 0;
        for (int i = 0; i < targetCount; i++)
        {
            target = targets[i];
            if (filter.test(this)) targets[w++] = targets[i];
        }
        Arrays.fill(targets, w, targetCount, null);
        targetCount = w;
        target = null;
    }

    // ======================== WORLD READS ========================
    @Nullable
    public Ref<EntityStore> subject(int subject)
    {
        return switch (subject)
        {
            case Symbol.S_OWNER -> owner;
            case Symbol.S_TARGET -> target;
            case Symbol.S_CASTER -> caster;
            default -> self;
        };
    }

    /** Position of an entity into {@code out}; false when it has none. */
    public boolean position(@Nullable Ref<EntityStore> ref, Vector3d out)
    {
        if (ref == null || !ref.isValid()) return false;
        TransformComponent t = access.getComponent(ref, TransformComponent.getComponentType());
        if (t == null) return false;
        out.set(t.getPosition());
        return true;
    }

    /** Facing of an entity (head if it has one, body otherwise) into {@code out} as a unit vector. */
    public boolean facing(@Nullable Ref<EntityStore> ref, Vector3d out)
    {
        if (ref == null || !ref.isValid()) return false;
        if (castLane != null && !Float.isNaN(castLane.aimYaw) && OwnedRoster.same(ref, caster))
        {
            lastYaw = castLane.aimYaw;
            lastPitch = castLane.aimPitch;
            Vector3dUtil.setYawPitch(lastYaw, lastPitch, out);
            return true;
        }
        HeadRotation head = access.getComponent(ref, HeadRotation.getComponentType());
        Rotation3f rot = null;
        if (head != null) rot = head.getRotation();
        else
        {
            TransformComponent t = access.getComponent(ref, TransformComponent.getComponentType());
            if (t != null) rot = t.getRotation();
        }
        if (rot == null || Float.isNaN(rot.yaw()) || Float.isNaN(rot.pitch())) return false;
        lastYaw = rot.yaw();
        lastPitch = rot.pitch();
        Vector3dUtil.setYawPitch(rot.yaw(), rot.pitch(), out);
        return true;
    }

    /**
     * Which way self points, as a unit vector: an owned entity's travel heading (what it was aimed or
     * launched along), else self's look.
     */
    public boolean heading(Vector3d out)
    {
        if (owned != null && (owned.dirX != 0f || owned.dirY != 0f || owned.dirZ != 0f))
        {
            out.set(owned.dirX, owned.dirY, owned.dirZ);
            double len = out.length();
            if (len > 1e-6)
            {
                out.mul(1.0 / len);
                return true;
            }
        }
        return facing(self, out);
    }

    public static final int DIR_NONE = 0, DIR_FORWARD = 1, DIR_BACK = 2, DIR_LEFT = 3, DIR_RIGHT = 4;

    /**
     * The horizontal direction an entity is moving into {@code out}, unnormalised: for a player the
     * velocity its client reports (so the held WASD keys), for anything else its physics velocity.
     * False when it is standing still.
     */
    public boolean moving(@Nullable Ref<EntityStore> ref, Vector3d out)
    {
        if (ref == null || !ref.isValid()) return false;
        // The caster of a running cast moves the way it did at the PRESS: a second dodge must not
        // follow the slide of the first, and a settled Dodge-key press fires ticks after it was made.
        if (castLane != null && OwnedRoster.same(ref, caster))
        {
            // None from the client means it reported nothing useful; the velocity at the press is the fallback.
            if (castLane.steer > 0) return steered(castLane.steer, ref, out);
            out.set(castLane.moveX, 0, castLane.moveZ);
            return castLane.moved;
        }
        return Casts.moving(access, ref, out);
    }

    /**
     * The way the caster's keys steered as a flat unit direction into {@code out}, from the client's own report
     * and never from velocity (a body frozen in place still steers). False with no report or no key held.
     */
    public boolean keysSteered(@Nullable Ref<EntityStore> ref, Vector3d out)
    {
        if (ref == null || !ref.isValid() || castLane == null || castLane.steer <= 0 || !OwnedRoster.same(ref, caster)) return false;
        if (!steered(castLane.steer, ref, out)) return false;
        double l = Math.sqrt(out.x * out.x + out.z * out.z);
        if (l < 1e-4) return false;
        out.set(out.x / l, 0, out.z / l);
        return true;
    }

    /**
     * The way the keys steered (a MovementDirection), turned into a world direction around the flat
     * facing at the press. None = standing still.
     */
    private boolean steered(int steer, Ref<EntityStore> ref, Vector3d out)
    {
        float ahead, side;
        switch (MovementDirection.values()[steer])
        {
            case Forward -> { ahead = 1; side = 0; }
            case Back -> { ahead = -1; side = 0; }
            case Left -> { ahead = 0; side = -1; }
            case Right -> { ahead = 0; side = 1; }
            case ForwardLeft -> { ahead = 1; side = -1; }
            case ForwardRight -> { ahead = 1; side = 1; }
            case BackLeft -> { ahead = -1; side = -1; }
            case BackRight -> { ahead = -1; side = 1; }
            default ->
            {
                out.set(0, 0, 0);
                return false;
            }
        }
        Vector3d f = new Vector3d();
        if (!facing(ref, f)) f.set(0, 0, 1);
        double fl = Math.sqrt(f.x * f.x + f.z * f.z);
        double fx = fl > 1e-4 ? f.x / fl : 0, fz = fl > 1e-4 ? f.z / fl : 1;
        // Right of a horizontal heading (x, z) is (-z, x).
        out.set(fx * ahead - fz * side, 0, fz * ahead + fx * side);
        return true;
    }

    /** Which way an entity moves relative to where it faces: one of {@code DIR_*}, by 90° sectors. */
    public int direction(@Nullable Ref<EntityStore> ref)
    {
        if (castLane != null && castLane.steer > 0 && OwnedRoster.same(ref, caster))
        {
            return switch (MovementDirection.values()[castLane.steer])
            {
                case Forward, ForwardLeft, ForwardRight -> DIR_FORWARD;
                case Back, BackLeft, BackRight -> DIR_BACK;
                case Left -> DIR_LEFT;
                case Right -> DIR_RIGHT;
                default -> DIR_NONE;
            };
        }
        Vector3d move = new Vector3d(), face = new Vector3d();
        if (!moving(ref, move) || !facing(ref, face)) return DIR_NONE;
        double fx = face.x, fz = face.z, fl = Math.sqrt(fx * fx + fz * fz);
        if (fl < 1e-4) return DIR_NONE;
        fx /= fl;
        fz /= fl;
        double ml = Math.sqrt(move.x * move.x + move.z * move.z);
        double ahead = (move.x * fx + move.z * fz) / ml;
        // Right of a horizontal heading (x, z) is (-z, x).
        double right = (move.x * -fz + move.z * fx) / ml;
        if (Math.abs(ahead) >= Math.abs(right)) return ahead >= 0 ? DIR_FORWARD : DIR_BACK;
        return right >= 0 ? DIR_RIGHT : DIR_LEFT;
    }

    public float seconds(long ticks) {
        return ticks / (float) tps;
    }

    public long ticks(float seconds) {
        return Math.max(0L, Math.round(seconds * tps));
    }

    /** Deterministic per run: seeded from tick, cast and self. In [0, 1). */
    public float random()
    {
        rng ^= rng << 13;
        rng ^= rng >>> 7;
        rng ^= rng << 17;
        return (rng >>> 40) / (float) (1L << 24);
    }

    // ======================== EXPRESSION ENV ========================
    @Override
    public float[] stack() {
        return stack;
    }

    @Override
    public float load(Symbol s)
    {
        switch (s.kind())
        {
            case Symbol.K_PARAM: return s.index() < params.length ? params[s.index()] : 0f;
            case Symbol.K_VAR: return s.index() < vars.length ? vars[s.index()] : 0f;
            case Symbol.K_LEVEL: return level;
            case Symbol.K_LEVEL_OF: return levelOf(s.index());
            case Symbol.K_CHARGE: return charge;
            case Symbol.K_CHARGE_TIME: return chargeTime;
            case Symbol.K_CHARGE_PROGRESS: return chargeProgress;
            case Symbol.K_CHARGE_RATIO: return chargeRatio;
            case Symbol.K_CHAIN: return chain;
            case Symbol.K_CONFIG: return Ability7Config.value(s.index());
            case Symbol.K_AGE: return seconds(now - beginTick);
            case Symbol.K_STATE: return owned != null ? owned.state : 0f;
            case Symbol.K_STAT: return stat(subject(s.subject()), s.index(), false);
            case Symbol.K_STAT_MAX: return stat(subject(s.subject()), s.index(), true);
            case Symbol.K_GROUP_COUNT: return groupCount(subject(s.subject()), s.index());
            case Symbol.K_STATUS: return status(subject(s.subject()), s.index());
            case Symbol.K_MOVEMENT: return movement(subject(s.subject()), s.index()) ? 1f : 0f;
            case Symbol.K_RELATION: return relation(s.index()) ? 1f : 0f;
            case Symbol.K_DISTANCE: return distance();
            case Symbol.K_ACTIVE: return moveActive(s.index()) ? 1f : 0f;
            case Symbol.K_AIR_TIME: return airTime(subject(s.subject()));
            case Symbol.K_RANDOM: return random();
            case Symbol.K_FOUND: return targetCount;
            case Symbol.K_FOCUSED: return set != null && slot >= 0 && set.focusedInstance == slot ? 1f : 0f;
            case Symbol.K_COOLING: return cooling(s.arg(), s.index());
            case Symbol.K_EFFECT: return hasEffect(subject(s.subject()), s.index()) ? 1f : 0f;
            case Symbol.K_HIT: return hit[s.index()];
            case Symbol.K_POSITION: return axis(subject(s.subject()), s.index());
            default: return Ability7.extensions().readTerm(this, s);
        }
    }

    /** Whether {@code ref} wears native entity effect {@code effect} (an asset index). */
    public boolean hasEffect(@Nullable Ref<EntityStore> ref, int effect)
    {
        if (ref == null || !ref.isValid()) return false;
        EffectControllerComponent c = access.getComponent(ref, EffectControllerComponent.getComponentType());
        return c != null && c.hasEffect(effect);
    }

    /** {@code Cooling(X)}: moves in scope still locked by a cooldown or a drained pool. */
    private float cooling(int scope, int index)
    {
        AbilitySet s = set;
        if (s == null && caster != null && caster.isValid()) s = access.getComponent(caster, Ability7.abilitySetType());
        if (s == null) return 0f;
        int locked = 0;
        for (int i = 0; i < s.count(); i++)
        {
            AbilitySet.Instance inst = s.get(i);
            if (inst.resolved == null || !Casts.inCooldownScope(inst, i, slot, scope, index)) continue;
            locked += Casts.lockedMoves(inst, now);
        }
        return locked;
    }

    /** Seconds since an entity last stood on ground; a step down a block edge is a tick or two, a jump far more. */
    private float airTime(@Nullable Ref<EntityStore> ref)
    {
        if (ref == null || !ref.isValid() || movement(ref, Symbol.M_GROUNDED)) return 0f;
        CastState cast = access.getComponent(ref, Ability7.castStateType());
        return cast == null || cast.groundTick <= 0 ? 0f : seconds(now - cast.groundTick);
    }

    /** Whether a move (by interned name) of the running ability is charging or active on any lane. */
    private boolean moveActive(int nameId)
    {
        if (set == null || slot < 0 || caster == null || !caster.isValid()) return false;
        CastState cast = access.getComponent(caster, Ability7.castStateType());
        if (cast == null) return false;
        String name = Symbols.name(nameId);
        for (CastState.Lane l : cast.lanes)
        {
            if (l.slot != slot || (l.phase != CastState.CHARGE && l.phase != CastState.ACTIVE)) continue;
            CompiledMove m = Casts.activeMove(set, l);
            if (m != null && m.name.equals(name)) return true;
        }
        return false;
    }

    private float levelOf(int abilityIndex)
    {
        AbilitySet s = set;
        if (s == null && caster != null && caster.isValid()) s = access.getComponent(caster, Ability7.abilitySetType());
        if (s == null) return 0f;
        int i = s.slotOf(abilityIndex);
        return i >= 0 ? s.get(i).level : 0f;
    }

    public float stat(@Nullable Ref<EntityStore> ref, int index, boolean max)
    {
        if (ref == null || !ref.isValid()) return 0f;
        EntityStatMap stats = access.getComponent(ref, EntityStatMap.getComponentType());
        if (stats == null) return 0f;
        EntityStatValue v = stats.get(index);
        if (v == null) return 0f;
        return max ? v.getMax() : v.get();
    }

    private float groupCount(@Nullable Ref<EntityStore> ref, int group)
    {
        if (ref == null || !ref.isValid()) return 0f;
        OwnedRoster roster = access.getComponent(ref, Ability7.rosterType());
        return roster != null ? roster.groupCount(group) : 0f;
    }

    /** Typed status, family or row: {@link Statuses} decides. */
    private float status(@Nullable Ref<EntityStore> ref, int id) {
        return Statuses.stacks(access, ref, id, now);
    }

    private boolean movement(@Nullable Ref<EntityStore> ref, int which)
    {
        if (ref == null || !ref.isValid()) return false;
        MovementStatesComponent c = access.getComponent(ref, MovementStatesComponent.getComponentType());
        MovementStates m = c != null ? c.getMovementStates() : null;
        if (m == null) return which == Symbol.M_GROUNDED;
        return switch (which)
        {
            case Symbol.M_AIRBORNE -> !m.onGround && !m.climbing && !m.swimming;
            case Symbol.M_GROUNDED -> m.onGround || m.climbing || m.swimming;
            case Symbol.M_SNEAKING -> m.crouching || m.forcedCrouching;
            case Symbol.M_RUNNING -> m.running || m.sprinting;
            case Symbol.M_JUMPING -> m.jumping;
            case Symbol.M_SWIMMING -> m.swimming;
            case Symbol.M_FLYING -> m.flying;
            case Symbol.M_GLIDING -> m.gliding;
            default -> false;
        };
    }

    /**
     * Relations of the current target to the caster. Hostile is "a living thing that is not us": not
     * the caster, not anything the caster owns. Faction-aware hostility belongs in an extension term.
     */
    public boolean relation(int which)
    {
        Ref<EntityStore> t = target;
        if (t == null || !t.isValid()) return false;
        switch (which)
        {
            case Symbol.R_SELF: return OwnedRoster.same(t, self);
            case Symbol.R_OWNER: return OwnedRoster.same(t, caster);
            case Symbol.R_OWNED: return ownedByCaster(t);
            case Symbol.R_PLAYER: return access.getComponent(t, Player.getComponentType()) != null;
            case Symbol.R_NPC: return access.getComponent(t, NPCComponent.getComponentType()) != null;
            case Symbol.R_ALIVE: return alive(t);
            case Symbol.R_FRIENDLY: return OwnedRoster.same(t, caster) || OwnedRoster.same(t, self) || ownedByCaster(t);
            case Symbol.R_HOSTILE: return alive(t) && !OwnedRoster.same(t, caster) && !OwnedRoster.same(t, self) && !ownedByCaster(t);
            default: return false;
        }
    }

    private boolean ownedByCaster(Ref<EntityStore> t)
    {
        Owned o = access.getComponent(t, Ability7.ownedType());
        return o != null && OwnedRoster.same(o.ownerRef, caster);
    }

    public boolean alive(Ref<EntityStore> t)
    {
        if (access.getComponent(t, DeathComponent.getComponentType()) != null) return false;
        EntityStatMap stats = access.getComponent(t, EntityStatMap.getComponentType());
        if (stats == null) return false;
        EntityStatValue hp = stats.get(DefaultEntityStatTypes.getHealth());
        return hp != null && hp.get() > 0f;
    }

    /** One axis of an entity's feet (0 x, 1 y, 2 z); 0 when it has no position. */
    private float axis(@Nullable Ref<EntityStore> ref, int axis)
    {
        if (!position(ref, scratch)) return 0f;
        return (float) (axis == 0 ? scratch.x : axis == 1 ? scratch.y : scratch.z);
    }

    private float distance()
    {
        if (!position(self, scratch)) return 0f;
        double x = scratch.x, y = scratch.y, z = scratch.z;
        if (!position(target, scratch)) return 0f;
        return (float) Math.sqrt((scratch.x - x) * (scratch.x - x) + (scratch.y - y) * (scratch.y - y) + (scratch.z - z) * (scratch.z - z));
    }
}
