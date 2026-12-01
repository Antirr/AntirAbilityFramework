package me.antir.abilityframework.builtin.ability3.component.construct.behaviors;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.core.shape.Shape;
import me.antir.abilityframework.builtin.ability3.core.shape.SphereShape;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;
import me.antir.abilityframework.builtin.ability3.core.program.ProgramBuilder;
import me.antir.abilityframework.builtin.ability3.core.shape.ShapeValue;
import me.antir.abilityframework.builtin.ability3.data.ScaledFloat;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Shape + occupant tracking (design doc 8.7): the AreaSystem snapshots overlap at the
 * configured interval and diffs against the previous occupant set — OnEnter / OnLeave /
 * WhileInside, far cheaper than per-tick containment. Doubles as its own JSON
 * definition (the "Area" block on SpawnConstruct); the spawned copy carries the runtime
 * state. Session-scoped like all construct components in this phase.
 */
public class Area implements Component<EntityStore>
{
    public static final BuilderCodec<Area> CODEC = BuilderCodec.builder(Area.class, Area::new)
        .append(new KeyedCodec<>("Shape", ShapeValue.CODEC, true), (a, v) -> a.shape = v, a -> a.shape).add()
        .append(new KeyedCodec<>("SnapshotIntervalSeconds", ScaledFloat.CODEC), (a, v) -> a.snapshotIntervalSeconds = v, a -> a.snapshotIntervalSeconds).add()
        .append(new KeyedCodec<>("OnEnter", ActionList.CODEC), (a, v) -> a.onEnter = v, a -> a.onEnter).add()
        .append(new KeyedCodec<>("OnLeave", ActionList.CODEC), (a, v) -> a.onLeave = v, a -> a.onLeave).add()
        .append(new KeyedCodec<>("WhileInside", ActionList.CODEC), (a, v) -> a.whileInside = v, a -> a.whileInside)
        .documentation("Runs every snapshot with all current occupants as the target buffer.").add()
        .append(new KeyedCodec<>("IncludeOwner", com.hypixel.hytale.codec.Codec.BOOLEAN), (a, v) -> a.includeOwner = v, a -> a.includeOwner).add()
        .build();

    private ShapeValue shape = ShapeValue.of(new SphereShape(4.0f));
    private ScaledFloat snapshotIntervalSeconds = ScaledFloat.of(0.5f);
    private ActionList onEnter = ActionList.EMPTY;
    private ActionList onLeave = ActionList.EMPTY;
    private ActionList whileInside = ActionList.EMPTY;
    private boolean includeOwner;

    // Runtime state (per spawned copy). Occupants are double-buffered: the AreaSystem
    // swaps current/previous each snapshot instead of copying the map.
    private transient AbilityProgram program;
    private transient int level = 1;
    private transient long nextSnapshotTick;
    /** Whether the one-time pulse-phase offset has been applied (see ConstructMakeup.pulsePhase). */
    private transient boolean phased;
    private transient Map<UUID, Ref<EntityStore>> occupants = new HashMap<>();
    private transient Map<UUID, Ref<EntityStore>> previousOccupants = new HashMap<>();
    private final transient java.util.ArrayList<Ref<EntityStore>> insideScratch = new java.util.ArrayList<>();

    public static ComponentType<EntityStore, Area> getComponentType() {
        return AbilitiesModule.areaType();
    }

    /**
     * Programmatic construction for code-spawned constructs (barriers). The hook lists
     * must already be linked and compiled into the program the caller arms. The shape
     * resolves here — ShapeValue.get() returns null until resolved, and an unresolved
     * shape makes the AreaSystem skip the area entirely (no occupants, ever).
     */
    public static Area of(Shape shape, float snapshotIntervalSeconds,
                          boolean includeOwner, ActionList onEnter, ActionList onLeave)
    {
        Area area = new Area();
        area.shape = ShapeValue.of(shape);
        area.shape.resolve(new LinkContext("code-area", 1), "Shape");
        area.snapshotIntervalSeconds = ScaledFloat.of(snapshotIntervalSeconds);
        area.includeOwner = includeOwner;
        area.onEnter = onEnter != null ? onEnter : ActionList.EMPTY;
        area.onLeave = onLeave != null ? onLeave : ActionList.EMPTY;
        return area;
    }

    public void link(LinkContext ctx)
    {
        shape.resolve(ctx, "Shape");
        snapshotIntervalSeconds.resolve(ctx, "SnapshotIntervalSeconds");
        snapshotIntervalSeconds.validateRange(ctx, "SnapshotIntervalSeconds", 0.05f, 60.0f);
        onEnter.link(ctx, "OnEnter");
        onLeave.link(ctx, "OnLeave");
        whileInside.link(ctx, "WhileInside");
    }

    public void compileChildren(ProgramBuilder builder)
    {
        onEnter.compile(builder);
        onLeave.compile(builder);
        whileInside.compile(builder);
    }

    public Shape shape() {
        return shape.get();
    }

    public int snapshotTicks(int tps, int level) {
        return Math.max(1, Math.round(snapshotIntervalSeconds.get(level) * tps));
    }

    public ActionList onEnter() {
        return onEnter;
    }

    public ActionList onLeave() {
        return onLeave;
    }

    public ActionList whileInside() {
        return whileInside;
    }

    public boolean includeOwner() {
        return includeOwner;
    }

    public AbilityProgram program() {
        return program;
    }

    public int level() {
        return level;
    }

    public void arm(AbilityProgram program, int level)
    {
        this.program = program;
        this.level = level;
    }

    public long nextSnapshotTick() {
        return nextSnapshotTick;
    }

    public void setNextSnapshotTick(long tick)
    {
        nextSnapshotTick = tick;
    }

    public boolean phased() {
        return phased;
    }

    public void markPhased() {
        phased = true;
    }

    public Map<UUID, Ref<EntityStore>> occupants() {
        return occupants;
    }

    /**
     * Rotates the occupant buffers for a new snapshot: the old current set is returned
     * as "previous"; {@link #occupants()} is the other (cleared) buffer to refill.
     */
    public Map<UUID, Ref<EntityStore>> swapOccupants()
    {
        Map<UUID, Ref<EntityStore>> previous = occupants;
        occupants = previousOccupants;
        previousOccupants = previous;
        occupants.clear();
        return previous;
    }

    /** Reusable per-snapshot occupant list (one Area snapshots at a time). */
    public java.util.ArrayList<Ref<EntityStore>> insideScratch()
    {
        insideScratch.clear();
        return insideScratch;
    }

    @Override
    public Component<EntityStore> clone()
    {
        Area copy = new Area();
        copy.shape = shape;
        copy.snapshotIntervalSeconds = snapshotIntervalSeconds;
        copy.onEnter = onEnter;
        copy.onLeave = onLeave;
        copy.whileInside = whileInside;
        copy.includeOwner = includeOwner;
        copy.program = program;
        copy.level = level;
        return copy;
    }
}
