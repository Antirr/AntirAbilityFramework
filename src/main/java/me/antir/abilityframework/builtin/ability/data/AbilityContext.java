package me.antir.abilityframework.builtin.ability.data;

import me.antir.abilityframework.data.XorShiftRandom;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.ints.IntSet;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityCast;
import me.antir.abilityframework.builtin.ability.components.AbilityCooldownsComponent;
import me.antir.abilityframework.builtin.ability.components.AbilityDataComponent;
import me.antir.abilityframework.builtin.ability.data.cast.CastLanes;
import me.antir.abilityframework.components.PendingAttach;
import me.antir.abilityframework.builtin.ability.components.ValueOverridesComponent;
import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructEntity;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerSignal;
import me.antir.abilityframework.builtin.ability.data.actions.resource.CooldownCost;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.builtin.ability.data.keys.ChargeGroups;
import me.antir.abilityframework.builtin.ability.data.keys.DataKey;
import me.antir.abilityframework.builtin.ability.data.keys.DataObservers;
import me.antir.abilityframework.builtin.ability.data.keys.DeclaredKeys;
import me.antir.abilityframework.builtin.ability.data.keys.WindowTable;
import me.antir.abilityframework.builtin.ability.data.values.FieldPath;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * One execution for one tick: the caster, the cast it is running, and the program counter.
 *
 * <ul>
 * <li>Built per execution and discarded at the end of the tick. The data arrays are aliased from the
 *     {@link AbilityCast} (allocated once at activation, never resized), so writes land on the cast.</li>
 * <li>Input presses, triggers, NPC decisions and commands all run the same program through this, so a
 *     gate is the execution itself up to the point something calls {@link #stop}.</li>
 * </ul>
 */
public class AbilityContext
{
    /** How much of a tick counter survives being stored in a float. */
    private static final long STAMP_MASK = 0xFFFFFFL;

    // ======================== FLOW ========================
    /** Fall through to the next instruction. */
    public static final byte RUN = 0;
    /** Stay on this instruction; resolve on a later tick. */
    public static final byte PARK = 1;
    /** The cast ends here. */
    public static final byte STOP = 2;

    /** Why a cast ended. Diagnostic only: the runner treats every reason the same. */
    public static final int END_COMPLETE = 0;
    /** The hold came up. */
    public static final int END_RELEASED = 1;
    /** Something external stopped it: damage, a stun, a competing cast. */
    public static final int END_INTERRUPTED = 2;
    /** A cost or an upkeep could not be paid. */
    public static final int END_UNPAID = 3;
    /** A requirement was not met. */
    public static final int END_REFUSED = 4;

    /** What the runner does after the current instruction: {@link #RUN}, {@link #PARK} or {@link #STOP}. */
    public byte flow = RUN;

    /** Where the runner continues. Pre-set to {@code pc + 1} before every instruction. */
    public int pc;

    /** Diagnostic only. Nothing branches on it. */
    public int endReason = END_COMPLETE;

    /**
     * What refused the cast, in the author's spelling ({@code "CursedEnergy"}, {@code "cooldown
     * Fire_Ball/Cast"}). Diagnostic only; precomputed at compile so the failure path allocates nothing.
     */
    @Nullable
    public String blocked;

    /**
     * A probe: run the gate, answer whether it passed, commit nothing. The precheck is the cast itself
     * up to the first cost, never a parallel implementation that could drift from it.
     */
    public boolean probing;

    /**
     * Whether anything run since this was last cleared did something. Separate from {@link #flow}:
     * an empty loop must not end the cast, but a selector option whose only loop was empty must not
     * claim its slot. Only actions that can do nothing (loops, progress meters) set it.
     */
    public boolean worked;

    /**
     * Whether the runner will reach an end for this execution. Set by activation, resume and
     * interrupt; contexts from {@code contextOn} (construct lists, reactions, pulses, transitions) are
     * never finished, so deferred work such as a cooldown must commit immediately there.
     */
    private boolean hasEnd;

    /**
     * A construct's params while the spawner is stamping them, else null. Lets {@code Lifetime} and
     * {@code Pulse} expressions resolve against the block being built before the entity exists.
     */
    @Nullable
    public float[] stamped;

    // ======================== IDENTITY ========================
    @Nonnull
    private final Ref<EntityStore> casterRef;
    @Nonnull
    private final ComponentAccessor<EntityStore> store;
    @Nonnull
    private final AbilityCast cast;
    /** {@code cast.duration}, aliased: the clock of whatever is parked. */
    @Nonnull
    private final AbilityCast.Duration duration;

    /** The caster's live Cast-bound modifiers, or null. Cached because every value resolve reads it. */
    @Nullable
    private final ValueOverridesComponent valueOverrides;

    // ======================== ALIASED CAST STATE ========================
    /** Resolved {@code Stage.CAST} values. */
    public float[] scratch;
    public float[] data;
    public float[] base;
    public WindowTable windows;

    // ======================== EXECUTION STATE ========================
    public long tick;
    /**
     * Only a fallback for contexts built without a world (systems pass {@code World.getTps()}). Must
     * stay Hytale's real 30: pacing code measures margins in the rounding.
     */
    public int tps = 30;

    /**
     * Seconds of work the current instruction stands for (0 = one tick). Per-second actions scale by
     * this so retuning a pulse interval does not retune strength. Set by the channel or selector
     * option around its body, never by the action.
     */
    private float pulseSeconds;

    /** The per-victim subject seeded by whatever raised the cast, or null. */
    @Nullable
    private Ref<EntityStore> seededTarget;

    /** The signal a marker reaction is running for, or null. Read by {@code $Signal.Amount}, written by {@code Cancel}. */
    @Nullable
    private MarkerSignal.Signal signal;

    /** The member a loop is on, as its source's interned id ({@code $Each}). Restored by the loop. */
    private int element = NO_ELEMENT;

    /** Where a block loop currently is. Only meaningful while {@link #hasBlock} is true. */
    private int blockX;
    private int blockY;
    private int blockZ;
    private boolean hasBlock;

    /**
     * Where the subject in scope was struck, when the binder knew. Optional because a sphere does not
     * know a contact point; impact effects fall back to the body.
     */
    private double hitX;
    private double hitY;
    private double hitZ;
    private boolean hasHit;

    // ======================== RESOLVED-ONCE CASTER COMPONENTS ========================
    @Nullable
    private AbilityDataComponent entityData;
    private boolean entityDataResolved;

    @Nullable
    private AbilityCooldownsComponent cooldowns;
    private boolean cooldownsResolved;

    /** Negative until first asked. */
    private int chargeGroup = -1;

    /** Made on first draw. */
    @Nullable
    private XorShiftRandom rng;

    public AbilityContext(@Nonnull ComponentAccessor<EntityStore> store, @Nonnull Ref<EntityStore> casterRef,
                          @Nonnull AbilityCast cast,
                          @Nullable ValueOverridesComponent valueOverrides, long tick, int tps)
    {
        this.store = store;
        this.casterRef = casterRef;
        this.cast = cast;
        this.duration = cast.duration;
        this.valueOverrides = valueOverrides;
        this.tick = tick;
        this.tps = tps;

        this.scratch = cast.scratch;
        this.data = cast.data;
        this.base = cast.base;
        this.windows = cast.windows;
    }

    // ======================== FLOW CONTROL ========================
    public void park()
    {
        this.flow = PARK;
    }

    public void run()
    {
        this.flow = RUN;
    }

    public void jump(int target)
    {
        this.pc = target;
        this.flow = RUN;
    }

    /** End the cast here. Only the first reason is kept. */
    public void stop(int reason)
    {
        this.flow = STOP;
        if (this.endReason == END_COMPLETE) this.endReason = reason;
    }

    public void stop() {
        stop(END_COMPLETE);
    }

    public boolean isStopped() {
        return this.flow == STOP;
    }

    // ======================== ACCESS ========================
    @Nonnull
    public Ref<EntityStore> getCasterRef() {
        return this.casterRef;
    }

    /**
     * Who is responsible for this execution, as a UUID that survives relogs: the caster, or the
     * caster's owner when the caster is a construct. One hop suffices because {@code Spawn} stamps the
     * spawner's own responsible id.
     */
    @Nullable
    public UUID getResponsibleUuid()
    {
        if (!this.casterRef.isValid()) return null;

        ConstructEntity construct = getComponent(this.casterRef, ConstructEntity.getComponentType());
        if (construct != null && construct.ownerUuid != null) return construct.ownerUuid;

        UUIDComponent id = getComponent(this.casterRef, UUIDComponent.getComponentType());
        return id != null ? id.getUuid() : null;
    }

    @Nonnull
    public World world() {
        return this.store.getExternalData().getWorld();
    }

    public ComponentAccessor<EntityStore> getStore() {
        return this.store;
    }

    /**
     * The store as a {@link CommandBuffer}, for world mutations that must be queued (effects,
     * animations, sounds). Null only for a hand-built context.
     */
    @Nullable
    public CommandBuffer<EntityStore> commandBuffer() {
        return this.store instanceof CommandBuffer<EntityStore> buffer ? buffer : null;
    }

    @Nonnull
    public AbilityCast cast() {
        return this.cast;
    }

    @Nonnull
    public AbilityCast.Duration duration() {
        return this.duration;
    }

    @Nullable
    public Program program() {
        return this.cast.program;
    }

    /**
     * The ability id this execution is about, or empty. Not just {@code program().id()}: a bind
     * condition runs on {@link Program#EMPTY} with only the ability index set
     * ({@code CastGateSystems.ResolveMove}), and an empty id reads as "all abilities" to terms like
     * {@code SummonTerm}. Falls back to the index name.
     */
    @Nonnull
    public String abilityId()
    {
        Program program = this.cast.program;
        if (program != null && !program.id().isEmpty()) return program.id();

        String name = FieldPath.ABILITIES.name(this.cast.abilityId);
        return name != null ? name : "";
    }

    /** {@link #abilityId()} as a key, or {@link AbilityKey#NONE}. Read off the index first: no lookup by name. */
    public AbilityKey abilityKey()
    {
        AbilityKey key = AbilityKey.byIndex(this.cast.abilityId);
        if (key != null) return key;

        Program program = this.cast.program;
        return program != null ? AbilityKey.of(program.id()) : AbilityKey.NONE;
    }

    // ======================== COMPONENTS ========================
    /**
     * The committed component, or the one an {@link #ensureComponent} queued this tick. Null for a
     * removed entity or one that has neither.
     *
     * <p>Not a bare {@code getComponent}: that reads only the committed store, so an action list that
     * marks a target and then reads the mark would not see the mark it just placed.
     */
    @Nullable
    public <T extends Component<EntityStore>> T getComponent(@Nullable Ref<EntityStore> entityRef, ComponentType<EntityStore, T> componentType)
    {
        if (entityRef == null || !entityRef.isValid()) return null;
        return PendingAttach.find(this.store, entityRef, componentType, this.tick);
    }

    /**
     * The entity's component, attached if it had none. Null only for a removed entity.
     *
     * <p>Through {@link PendingAttach} rather than {@code ensureAndGetComponent}: the engine's reads
     * only the committed store, so two casts in one tick would both queue an add and the second flush
     * would crash the world thread.
     */
    @Nullable
    public <T extends Component<EntityStore>> T ensureComponent(@Nullable Ref<EntityStore> entityRef, ComponentType<EntityStore, T> componentType,
                                                                Supplier<T> factory)
    {
        if (entityRef == null || !entityRef.isValid()) return null;

        T component = PendingAttach.attach(this.store, entityRef, componentType, factory, this.tick);
        if (entityRef.equals(this.casterRef)) remember(componentType, component);
        return component;
    }

    /** Keeps the resolved-once caster fields in step with an attach, or they would go on answering null. */
    private void remember(ComponentType<EntityStore, ?> componentType, Component<EntityStore> component)
    {
        if (componentType == AbilityDataComponent.getComponentType())
        {
            this.entityData = (AbilityDataComponent) component;
            this.entityDataResolved = true;
        }
        else if (componentType == AbilityCooldownsComponent.getComponentType())
        {
            this.cooldowns = (AbilityCooldownsComponent) component;
            this.cooldownsResolved = true;
        }
    }

    @Nullable
    public ValueOverridesComponent getValueOverrides() {
        return this.valueOverrides;
    }

    /** Null means nothing is recovering, so a check never has to attach. */
    @Nullable
    public AbilityCooldownsComponent cooldowns()
    {
        if (!this.cooldownsResolved)
        {
            this.cooldowns = getComponent(this.casterRef, AbilityCooldownsComponent.getComponentType());
            this.cooldownsResolved = true;
        }
        return this.cooldowns;
    }

    // ======================== THE CAST IN FLIGHT ========================
    public boolean hasEnd() {
        return this.hasEnd;
    }

    public AbilityContext withEnd()
    {
        this.hasEnd = true;
        return this;
    }

    /** Other casts this caster has in flight, one per {@link CastLanes} lane. Resolved once. */
    @Nullable
    private AbilityCast[] inFlight;

    private AbilityCast[] inFlight()
    {
        if (this.inFlight == null)
        {
            this.inFlight = new AbilityCast[CastLanes.COUNT];
            if (!this.casterRef.isValid()) return this.inFlight;

            for (int lane = 0; lane < CastLanes.COUNT; lane++)
            {
                AbilityCast live = this.store.getComponent(this.casterRef, CastLanes.castType(lane));
                // Compare ids: a cast must never be refused on its own owed cooldown.
                this.inFlight[lane] = live != null && live.castId != this.cast.castId ? live : null;
            }
        }
        return this.inFlight;
    }

    /**
     * Whether another in-flight cast owes this cooldown row but has not armed it yet. Closes the
     * window between a press and the cast's end, where the table still reads the row as free.
     */
    public boolean cooldownOwedInFlight(int keyId)
    {
        for (AbilityCast live : inFlight())
        {
            if (live != null && live.owesCooldown(keyId)) return true;
        }
        return false;
    }

    /** The owed TAG row on a cast in flight that would gate these tags, or null. */
    @Nullable
    public CooldownCost owedGatingInFlight(@Nullable IntSet abilityTags)
    {
        for (AbilityCast live : inFlight())
        {
            CooldownCost owed = live == null ? null : live.owedGating(abilityTags);
            if (owed != null) return owed;
        }
        return null;
    }

    @Nullable
    public AbilityDataComponent entityData()
    {
        if (!this.entityDataResolved)
        {
            this.entityData = getComponent(this.casterRef, AbilityDataComponent.getComponentType());
            this.entityDataResolved = true;
        }
        return this.entityData;
    }

    // ======================== CHARGE ========================
    /**
     * The charge group this execution builds into and reads from, resolved once. A construct uses its
     * own stamped group, not its program's ({@code "Construct/<id>"}), so it can read a charge its
     * caster handed it.
     */
    public int chargeGroup()
    {
        if (this.chargeGroup < 0)
            this.chargeGroup = ChargeGroups.resolve(this.store, this.casterRef, this.cast.abilityId);
        return this.chargeGroup;
    }

    /** The subject's data component, or the caster's (cached) when the target is null or the caster. */
    @Nullable
    public AbilityDataComponent chargeData(@Nullable Ref<EntityStore> target)
    {
        if (target == null || target == this.casterRef) return entityData();
        return getComponent(target, AbilityDataComponent.getComponentType());
    }

    /** The index into every baked table. */
    public int getLevel() {
        return this.cast.level;
    }

    public int getSlot() {
        return this.cast.slot;
    }

    public boolean inputHeld() {
        return this.cast.inputHeld;
    }

    @Nullable
    public Ref<EntityStore> getSeededTarget() {
        return this.seededTarget;
    }

    public AbilityContext seedTarget(@Nullable Ref<EntityStore> target)
    {
        this.seededTarget = target;
        return this;
    }

    @Nullable
    public MarkerSignal.Signal signal() {
        return this.signal;
    }

    public AbilityContext withSignal(@Nullable MarkerSignal.Signal signal)
    {
        this.signal = signal;
        return this;
    }

    // ======================== NOTES ========================
    // Named strings for this execution: the non-numeric counterpart of data keys (see Note).
    @Nullable
    private Map<String, String> notes;

    @Nullable
    public String note(@Nullable String name) {
        return this.notes == null || name == null ? null : this.notes.get(name);
    }

    /** A null or empty value clears the note, so readers have one spelling of "nothing". */
    public void setNote(String name, @Nullable String value)
    {
        if (name == null || name.isEmpty()) return;
        if (value == null || value.isEmpty())
        {
            if (this.notes != null) this.notes.remove(name);
            return;
        }
        if (this.notes == null) this.notes = new LinkedHashMap<>(4);
        this.notes.put(name, value);
    }

    /** Insertion-ordered, or null when none. */
    @Nullable
    public Map<String, String> notes() {
        return this.notes;
    }

    // ======================== ITERATION BINDINGS ========================
    // Where a loop parks its current element. Begin/end pairs return the previous value because loops
    // nest: an inner loop must restore the outer loop's binding, not clear it.
    /** No member in scope. Not zero, which is a legitimate interned id. */
    public static final int NO_ELEMENT = -1;

    public int element() {
        return this.element;
    }

    /** Returns the binding to restore. */
    public int beginElement(int id)
    {
        int previous = this.element;
        this.element = id;
        return previous;
    }

    public void endElement(int previous) {
        this.element = previous;
    }

    /** Returns the binding to restore. */
    @Nullable
    public Ref<EntityStore> beginTarget(@Nullable Ref<EntityStore> target)
    {
        Ref<EntityStore> previous = this.seededTarget;
        this.seededTarget = target;
        return previous;
    }

    public void endTarget(@Nullable Ref<EntityStore> previous) {
        this.seededTarget = previous;
    }

    public boolean hasBlock() {
        return this.hasBlock;
    }

    public int blockX() {
        return this.blockX;
    }

    public int blockY() {
        return this.blockY;
    }

    public int blockZ() {
        return this.blockZ;
    }

    /**
     * Binds or restores a position. The allocation-free form for hot paths (volume sweeps bind per
     * position); callers save the previous four fields in locals.
     */
    public void setBlock(int x, int y, int z, boolean present)
    {
        this.blockX = x;
        this.blockY = y;
        this.blockZ = z;
        this.hasBlock = present;
    }

    public boolean hasHit() {
        return this.hasHit;
    }

    public double hitX() {
        return this.hitX;
    }

    public double hitY() {
        return this.hitY;
    }

    public double hitZ() {
        return this.hitZ;
    }

    /** Binds or restores a strike point; callers save the previous values in locals (per-victim hot path). */
    public void setHit(double x, double y, double z, boolean present)
    {
        this.hitX = x;
        this.hitY = y;
        this.hitZ = z;
        this.hasHit = present;
    }

    // ======================== DATA ========================
    // value = base x PI(window contributions). Set/Add write the base; Mult multiplies the base and
    // compounds (chants); OverrideMult replaces one window's contribution (step ladders). Host
    // modifiers (ValueOverridesComponent) apply on read, so no write here can wipe them. Writing an
    // undeclared key is a no-op and reading one returns the key's identity.
    public DeclaredKeys declaredKeys() {
        return this.cast.declaredKeys;
    }

    /** TICK-staged values compare against this version to detect staleness. */
    public int dataVersion() {
        return this.cast.dataVersion;
    }

    public float get(DataKey key) {
        return read(key, null);
    }

    /**
     * Backs the {@code $Name} term ({@code AbilityVocabulary.registerNumberKey}).
     *
     * @param target the subject in scope, or null to read the caster
     */
    public float read(DataKey key, @Nullable Ref<EntityStore> target)
    {
        if (key.isCast())
        {
            int slot = this.cast.declaredKeys.slotOf(key.id());
            return slot < 0 ? key.identity() : this.data[slot];
        }

        AbilityDataComponent data = target == null || target == this.casterRef
            ? entityData() : getComponent(target, AbilityDataComponent.getComponentType());

        DataKey actual = readKey(key, data);
        return data != null ? data.get(actual) : actual.identity();
    }

    /**
     * Resolves a charge sentinel ({@code $Charge}) to the reader's own group's key, or {@code All}'s
     * where the shared ladder stands higher. Other keys pass through.
     */
    private DataKey readKey(DataKey key, @Nullable AbilityDataComponent data)
    {
        int sentinel = ChargeGroups.sentinel(key);
        if (sentinel < 0) return key;

        DataKey resolved = ChargeGroups.at(sentinel, ChargeGroups.standing(data, chargeGroup()));
        return resolved != null ? resolved : key;
    }

    /**
     * Writes always resolve to the reader's own group, never {@code All}, or one technique's chant
     * would feed every other. The spend clears both.
     */
    private DataKey writeKey(DataKey key)
    {
        int sentinel = ChargeGroups.sentinel(key);
        if (sentinel < 0) return key;

        DataKey resolved = ChargeGroups.at(sentinel, chargeGroup());
        return resolved != null ? resolved : key;
    }

    /** Replaces the base outright, and drops this key's window contributions with it. */
    public boolean set(DataKey key, float value) {
        return set(key, value, null);
    }

    public boolean add(DataKey key, float amount) {
        return add(key, amount, null);
    }

    /** Multiplies the base, so it compounds across writes. */
    public boolean multiply(DataKey key, float factor) {
        return multiply(key, factor, null);
    }

    /**
     * As {@link #set(DataKey, float)}, onto a named entity. A CAST-scoped key with a foreign target
     * returns false (the compiler already refuses that pairing in {@code Modify}).
     *
     * @param target the entity to write, or null for the caster
     */
    public boolean set(DataKey key, float value, @Nullable Ref<EntityStore> target) {
        return write(key, value, target, '=');
    }

    /** As {@link #add(DataKey, float)}, onto a named entity. */
    public boolean add(DataKey key, float amount, @Nullable Ref<EntityStore> target) {
        return write(key, amount, target, '+');
    }

    /** As {@link #multiply(DataKey, float)}, onto a named entity. */
    public boolean multiply(DataKey key, float factor, @Nullable Ref<EntityStore> target) {
        return write(key, factor, target, '*');
    }

    /** The body of set ({@code '='}), add ({@code '+'}) and multiply ({@code '*'}); only a set clears windows. */
    private boolean write(DataKey key, float operand, @Nullable Ref<EntityStore> target, char op)
    {
        Ref<EntityStore> entity = isElsewhere(target) ? target : null;
        if (entity != null && key.isCast()) return false;

        // Through read() so a charge sentinel adds to the ladder it would read and writes to its own.
        int slot = entity == null ? slotFor(key) : -1;
        float current = op == '=' ? 0.0f : slot < 0 ? read(key, entity) : this.base[slot];
        float next = op == '=' ? operand : op == '+' ? current + operand : current * operand;
        if (slot < 0) return writeEntity(key, next, entity);

        float before = this.data[slot];
        this.base[slot] = next;
        if (op == '=') this.windows.clearSlot(slot);
        return commit(key, slot, before);
    }

    /** A target equal to the caster takes the ordinary path, so it can still reach cast-scoped slots. */
    private boolean isElsewhere(@Nullable Ref<EntityStore> target) {
        return target != null && target != this.casterRef && !target.equals(this.casterRef);
    }

    /**
     * Replaces one window's multiplicative contribution, leaving other windows and the base alone.
     * Steps of one charge share a window, so step 3 contributes {@code 1.20}, not the product of all.
     */
    public boolean overrideMult(DataKey key, int window, float factor)
    {
        int slot = slotFor(key);
        if (slot < 0) return false;

        float before = this.data[slot];
        this.windows.put(slot, window, factor);
        return commit(key, slot, before);
    }

    public float compose(int slot)
    {
        float base = this.base[slot];
        return this.windows.isEmpty() ? base : base * this.windows.productFor(slot);
    }

    /** The one place a cast value changes: recompose, clamp, bump version, notify. */
    private boolean commit(DataKey key, int slot, float before)
    {
        float after = key.clamp(compose(slot));
        if (after == before) return false;

        this.data[slot] = after;
        this.cast.dataVersion++;
        if (!DataObservers.isEmpty(key)) DataObservers.changed(this, key, before, after);
        return true;
    }

    private int slotFor(DataKey key) {
        return key.isCast() ? this.cast.declaredKeys.slotOf(key.id()) : -1;
    }

    /**
     * ENTITY-scoped write. Returns false for an undeclared CAST key, so host systems can write blind.
     *
     * @param target null for the caster (uses the cached component)
     */
    private boolean writeEntity(DataKey rawKey, float value, @Nullable Ref<EntityStore> target)
    {
        if (rawKey.isCast()) return false;

        // The only write-side sentinel resolution; every writer funnels through here.
        DataKey key = writeKey(rawKey);

        if (target != null && !target.isValid()) return false;

        AbilityDataComponent existing = target == null ? entityData() : getComponent(target, AbilityDataComponent.getComponentType());
        float before = existing != null ? existing.get(key) : key.identity();
        float after = key.clamp(value);
        if (after == before) return false;

        AbilityDataComponent data = existing != null ? existing
            : ensureComponent(target == null ? this.casterRef : target, AbilityDataComponent.getComponentType(), AbilityDataComponent::new);
        if (data == null) return false;

        data.set(key, after);
        if (!DataObservers.isEmpty(key)) DataObservers.changed(this, key, before, after);
        return true;
    }

    // ======================== TIME ========================
    public long tick() {
        return this.tick;
    }

    public int tps() {
        return this.tps;
    }

    /**
     * Authored seconds as a tick count to add to {@link #tick()}. Rounds up (a sub-tick duration
     * still lasts one tick) and floors tps at 1. Non-positive seconds answer 0; callers decide what
     * "no deadline" means.
     */
    public long secondsToTicks(float seconds) {
        return seconds > 0.0f ? Math.max(1L, (long) Math.ceil(seconds * Math.max(1, this.tps))) : 0L;
    }

    /** What a per-second rate is multiplied by; one tick outside anything that occupies time. */
    public float pulseSeconds()
    {
        return this.pulseSeconds > 0.0f ? this.pulseSeconds : 1.0f / Math.max(1, this.tps);
    }

    /** Returns the previous value so nested callers restore rather than clear. */
    public float setPulseSeconds(float seconds)
    {
        float previous = this.pulseSeconds;
        this.pulseSeconds = seconds;
        return previous;
    }

    /**
     * The tick's low 24 bits (+1), storable exactly in a float data slot; a raw tick loses precision
     * past 2^24 (under a week at 30 tps). {@link #ticksSince} handles the wrap; consumers clamp gaps
     * anyway. The +1 keeps zero (an absent key) meaning "never".
     */
    public float stamp()
    {
        return (this.tick & STAMP_MASK) + 1;
    }

    // ======================== RANDOMNESS ========================
    /**
     * This execution's random stream, created lazily. Seeded from cast id, caster and tick; the tick
     * matters because each pulse of a channel gets a fresh context and would otherwise re-roll the
     * same stream. Advances within an execution; repeats for the same (cast, caster, tick).
     */
    public XorShiftRandom rng()
    {
        if (this.rng == null)
        {
            this.rng = new XorShiftRandom();
            this.rng.seed(this.cast.castId * 0x9E3779B97F4A7C15L
                ^ (this.casterRef.getIndex() + 1L) * 0xBF58476D1CE4E5B9L
                ^ this.tick * 0x94D049BB133111EBL);
        }
        return this.rng;
    }

    /** Ticks elapsed since a {@link #stamp}, or -1 when it was never taken. */
    public int ticksSince(float stamp)
    {
        int taken = (int) stamp - 1;
        if (taken < 0) return -1;
        return (int) ((this.tick - taken) & STAMP_MASK);
    }

    /** Seconds to whole ticks, floored at one so an authored non-zero duration never vanishes. */
    public int ticks(float seconds)
    {
        if (seconds <= 0.0f) return 0;
        int converted = Math.round(seconds * this.tps);
        return converted < 1 ? 1 : converted;
    }
}
