package me.antir.abilityframework.builtin.ability.data.actions.environment;

import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.tracker.NetworkId;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.components.constructEntities.Area;
import me.antir.abilityframework.builtin.ability.components.constructEntities.ConstructEntity;
import me.antir.abilityframework.builtin.ability.components.constructEntities.Reservoir;
import me.antir.abilityframework.builtin.ability.components.constructEntities.Structure;
import me.antir.abilityframework.builtin.ability.data.constructEntity.area.AreaDefinition;
import me.antir.abilityframework.builtin.ability.data.query.sources.Aim;
import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.Figure;
import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.Orientation;
import me.antir.abilityframework.builtin.ability.data.constructEntity.reservoir.ReservoirDefinition;
import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.StructureDefinition;
import me.antir.abilityframework.builtin.ability.systems.StructureSystems;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityRefs;
import me.antir.abilityframework.components.PendingAttach;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.constructEntity.Carry;
import me.antir.abilityframework.builtin.ability.data.program.AbilityStates;
import me.antir.abilityframework.builtin.ability.data.constructEntity.ConstructEntityDefinition;
import me.antir.abilityframework.builtin.ability.data.registry.ConstructEntityRegistry;
import me.antir.abilityframework.builtin.ability.data.constructEntity.Facing;
import me.antir.abilityframework.builtin.ability.data.constructEntity.Placement;
import me.antir.abilityframework.builtin.ability.data.constructEntity.Sweep;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;
import org.joml.Vector3d;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;

/**
 * Puts a construct in the world. The placement, stamping, cap and ownership helpers here are shared
 * with {@code Volley} (a volley is this verb in a loop with a fan of {@link Facing} poses) and with
 * debug spawn commands.
 *
 * <pre>
 * { "Spawn": { "Construct": "#Blue_Orb",
 *              "Set": { "Radius": "6 + 2 * $Charge", "Life": 12 },
 *              "At": { "Look": { "Range": "@Reach", "Pierce": 3 } },
 *              "Facing": { "Yaw": -20, "Roll": 90 },
 *              "Sweep": "Up",
 *              "Group": "Pull_Orb", "Cap": 3, "OnCap": "ReplaceOldest" } }
 * { "Spawn": { "Construct": "Red", "State": "Projectile", "Group": "Push_Orb", "Into": "Thrown" } }
 * </pre>
 *
 * <ul>
 * <li>{@code "Construct"}: interned (the construct may load after the ability); {@code #} optional.</li>
 * <li>{@code "Set"}: param overrides resolved in the caster's context and stamped onto the entity as
 *     a flat float block.</li>
 * <li>{@code "At"} ({@link Placement}) is where; {@code "Facing"} is which way, defaulting to the
 *     caster's look. Directional verbs run by the construct read this head.</li>
 * <li>{@code "Sweep"}: overrides the {@code Structure}'s formation order ({@link Sweep}).</li>
 * <li>{@code "Group"}, {@code "Cap"}, {@code "OnCap"} ({@code Fail} or {@code ReplaceOldest}): a
 *     stock counted on the spawner's {@link AbilityRefs}.</li>
 * <li>{@code "State"}: the state it is born in, by name at fire time; unknown names leave the
 *     default. Prefer this to a stamped flag, which has a default of its own.</li>
 * <li>{@code "Into"}: a hold ref for this one construct (newest wins). {@code Tell}/{@code Dismiss}
 *     resolve a group to its first member, so this is how to reach the latest. Valid from the next
 *     tick. Must differ from {@code Group}.</li>
 * <li>{@code "Carry"}: false to skip the construct's declared carry.</li>
 * <li>The construct's own list runs on its first tick: the buffered ref is not valid until flush.</li>
 * </ul>
 */
public final class Spawn implements IAction
{
    public static final int CAP_FAIL = 0;
    public static final int CAP_REPLACE_OLDEST = 1;

    /** Interned; resolved through the registry when it fires. */
    private final int def;

    /** Sparse: only what the author named. */
    private final int[] setSlots;
    private final Value[] setValues;

    private final Placement at;
    private final Facing facing;
    private final Sweep sweep;

    private final int group;
    @Nullable
    private final Value cap;
    private final int onCap;
    private final boolean carries;

    /** Null for the construct's default state. */
    @Nullable
    private final String bornState;

    /** 0 for none. */
    private final int into;

    public Spawn(int def, int[] setSlots, Value[] setValues, Placement at, Facing facing, Sweep sweep,
                 int group, @Nullable Value cap, int onCap, boolean carries,
                 @Nullable String bornState, int into)
    {
        this.def = def;
        this.setSlots = setSlots;
        this.setValues = setValues;
        this.at = at;
        this.facing = facing;
        this.sweep = sweep;
        this.group = group;
        this.cap = cap;
        this.onCap = onCap;
        this.carries = carries;
        this.bornState = bornState;
        this.into = into;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        int def = construct(body, config, out);
        if (def < 0) return;

        Overrides set = overrides(config, def, out);
        int group = group(config);

        out.emit(new Spawn(def, set.slots(), set.values(),
            Placement.compile(Bson.get(config, "At"), out),
            Facing.compile(Bson.get(config, "Facing"), out),
            Sweep.compile(Bson.get(config, "Sweep"), out),
            group, cap(config, out), onCap(config), carries(config),
            bornState(config), into(config, group, out)));
    }

    @Nullable
    public static String bornState(@Nullable BsonDocument config)
    {
        String named = Bson.str(config, "State", "");
        return named.isEmpty() ? null : named;
    }

    /** Refused when equal to the group, which would replace the stock with a hold of one. */
    public static int into(@Nullable BsonDocument config, int group, AbilityCompile out)
    {
        String named = Bson.str(config, "Into", "");
        if (named.isEmpty()) return 0;

        int key = AbilityRefs.KEYS.intern(named);
        if (key == group)
        {
            out.error("Into", "is the same name as this spawn's Group; a group is a stock resolved to"
                + " its FIRST member and an Into is the one just made, so they need separate names");
            return 0;
        }
        return key;
    }

    /** The named construct, interned, or -1 when none was named. */
    public static int construct(@Nullable BsonValue body, @Nullable BsonDocument config, AbilityCompile out)
    {
        String named = Bson.isScalar(body) ? Bson.asString(body) : Bson.str(config, "Construct", null);
        if (named == null || named.isEmpty())
        {
            out.error("Construct", "names the construct to put in the world");
            return -1;
        }

        String id = named.charAt(0) == '#' ? named.substring(1) : named;

        // Interned: the ability may compile before the construct file it names.
        return ConstructEntityRegistry.intern(id);
    }

    /** A compiled {@code Set} block. */
    public record Overrides(int[] slots, Value[] values)
    {
        public static final Overrides NONE = new Overrides(new int[0], new Value[0]);
    }

    /**
     * Binds {@code Set} names to param slots. If the construct has not loaded yet the slots are -1
     * and nothing is stamped; {@code AbilityModule.onConstructsLoaded} recompiles every program, and
     * that pass binds and reports typos.
     */
    public static Overrides overrides(@Nullable BsonDocument config, int def, AbilityCompile out)
    {
        BsonDocument set = Bson.doc(config, "Set");
        if (set == null) return Overrides.NONE;

        ConstructEntityDefinition known = ConstructEntityRegistry.of(def);
        int[] slots = new int[set.size()];
        Value[] values = new Value[slots.length];
        int written = 0;

        out.push("Set");
        try
        {
            for (Map.Entry<String, BsonValue> field : set.entrySet())
            {
                if (Bson.isComment(field.getKey())) continue;

                int slot = known != null ? known.paramSlot(field.getKey()) : -1;
                if (known != null && slot < 0)
                {
                    out.error(field.getKey(), "is not a param of construct #"
                        + ConstructEntityRegistry.NAMES.name(def));
                    continue;
                }
                slots[written] = slot;
                values[written] = out.value(field.getValue(), field.getKey(), 0.0f);
                written++;
            }
        }
        finally
        {
            out.pop();
        }
        return new Overrides(Arrays.copyOf(slots, written), Arrays.copyOf(values, written));
    }

    public static int group(@Nullable BsonDocument config) {
        return AbilityRefs.KEYS.intern(Bson.str(config, "Group", ""));
    }

    @Nullable
    public static Value cap(@Nullable BsonDocument config, AbilityCompile out) {
        return Bson.has(config, "Cap") ? out.value(Bson.get(config, "Cap"), "Cap", 0.0f) : null;
    }

    public static int onCap(@Nullable BsonDocument config) {
        return "ReplaceOldest".equalsIgnoreCase(Bson.str(config, "OnCap", "Fail"))
            ? CAP_REPLACE_OLDEST : CAP_FAIL;
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        ConstructEntityDefinition definition = ConstructEntityRegistry.of(this.def);
        if (definition == null) return;

        if (!(ctx.getStore() instanceof CommandBuffer<EntityStore> commandBuffer)) return;

        Vector3d at = this.at.resolve(ctx);
        if (at == null) return;

        if (!makeRoom(ctx, commandBuffer, this.group,
            this.cap != null ? Math.round(this.cap.get(ctx)) : 0, this.onCap, 1)) return;

        Carry.Spec carry = carry(this.carries, definition);
        place(ctx, commandBuffer, definition, at, this.facing.pose(ctx, at),
            stamp(ctx, definition, this.setSlots, this.setValues), this.group, this.sweep, carry,
            this.bornState, this.into);
        take(ctx, carry);
        ctx.worked = true;
    }

    /**
     * Takes the carried keys off the caster. Call once per authored spawn, however many constructs
     * it placed ({@link Carry#handOver}).
     */
    public static void take(AbilityContext ctx, Carry.Spec carry)
    {
        if (carry.isEmpty()) return;

        // A scratch construct re-armed from the same spec, rather than threaded out of place().
        ConstructEntity carried = new ConstructEntity();
        Carry.arm(carried, carry, ctx.chargeGroup());
        Carry.taken(ctx, carried);
    }

    /**
     * {@code "Carry": false} opts out of the construct's declared carry, for moves that spawn the
     * same construct without handing it the chant.
     */
    public static boolean carries(@Nullable BsonDocument config) {
        return Bson.bool(config, "Carry", true);
    }

    /** The construct's declared carry, or none when the spawn opted out. Shared with Volley. */
    static Carry.Spec carry(boolean carries, ConstructEntityDefinition definition) {
        return carries ? definition.carry() : Carry.Spec.EMPTY;
    }

    /**
     * Puts one construct in the world, from stamped params to the tracked reference.
     *
     * @param params    the stamped block; not shared between shots, since the entity keeps the array
     * @param bornState null for the definition's default
     * @param into      a ref to hold it under (newest wins), or 0
     */
    public static Ref<EntityStore> place(AbilityContext ctx, CommandBuffer<EntityStore> commandBuffer,
                                         ConstructEntityDefinition definition, Vector3d at,
                                         Facing.Pose pose, float[] params, int group, Sweep sweep,
                                         Carry.Spec carry, @Nullable String bornState, int into)
    {
        // With the construct's params in scope, so "@Life" reads the stamped block.
        float[] outer = ctx.stamped;
        ctx.stamped = params;
        float lifetime = definition.lifetime() != null ? definition.lifetime().get(ctx) : 0.0f;
        float pulse = definition.pulse() != null ? definition.pulse().get(ctx) : 0.0f;
        ctx.stamped = outer;

        Holder<EntityStore> holder =
            holderFor(ctx, definition, at, pose, params, lifetime, pulse, group, sweep, carry);

        // Before the add: the ref is not valid until the buffer flushes. Unknown names keep the default.
        if (bornState != null)
        {
            ConstructEntity born = holder.getComponent(ConstructEntity.getComponentType());
            int state = definition.states().indexOf(bornState);
            if (born != null && state != AbilityStates.UNKNOWN) born.state = (byte) state;
        }

        Ref<EntityStore> spawned = commandBuffer.addEntity(holder, AddReason.SPAWN);

        if (group != 0 || into != 0)
        {
            AbilityRefs owner = PendingAttach.attach(commandBuffer, ctx.getCasterRef(),
                AbilityRefs.getComponentType(), AbilityRefs::new, ctx.tick());
            if (group != 0) owner.spawned(group, spawned, ctx.tick());
            // hold, not spawned: a second spawn under the same name replaces.
            if (into != 0) owner.hold(into, spawned, ctx.tick());
        }
        return spawned;
    }

    /** A construct's params on its own defaults, with nothing overridden (what a debug spawn stamps). */
    public static float[] defaults(AbilityContext ctx, ConstructEntityDefinition definition)
    {
        float[] params = new float[definition.paramCount()];
        for (int slot = 0; slot < params.length; slot++)
        {
            Value fallback = definition.paramDefault(slot);
            params[slot] = fallback != null ? fallback.get(ctx) : 0.0f;
        }
        return params;
    }

    /**
     * Defaults with the overrides written over them, in the caster's context. A fresh array every
     * call: the entity keeps it.
     */
    public static float[] stamp(AbilityContext ctx, ConstructEntityDefinition definition,
                                int[] setSlots, Value[] setValues)
    {
        float[] params = defaults(ctx, definition);
        int count = params.length;
        for (int i = 0; i < setSlots.length; i++)
        {
            int slot = setSlots[i];
            if (slot >= 0 && slot < count) params[slot] = setValues[i].get(ctx);
        }
        return params;
    }

    /**
     * Enforces the group cap for {@code needed} constructs at once, so a volley either makes room
     * for every shot or refuses.
     *
     * @return whether the spawn may proceed
     */
    public static boolean makeRoom(AbilityContext ctx, CommandBuffer<EntityStore> commandBuffer,
                                   int group, int limit, int onCap, int needed)
    {
        if (group == 0 || limit <= 0) return true;

        AbilityRefs owner = ctx.getComponent(ctx.getCasterRef(), AbilityRefs.getComponentType());
        if (owner == null) return true;

        int live = owner.count(group, ctx.tick());
        if (live + needed <= limit) return true;
        if (onCap == CAP_FAIL) return false;

        for (int over = live + needed - limit; over > 0; over--)
        {
            Ref<EntityStore> oldest = owner.oldest(group, ctx.tick());
            if (oldest == null) break;

            owner.forget(oldest);
            // tryRemove: this read is against live store state and cannot see a removal of the same
            // entity already queued in this buffer.
            commandBuffer.tryRemoveEntity(oldest, RemoveReason.REMOVE);
        }
        return true;
    }

    /** The construct's whole entity, assembled but not added. Public for debug spawn commands. */
    public static Holder<EntityStore> holderFor(AbilityContext ctx, ConstructEntityDefinition definition,
                                                Vector3d at, Facing.Pose pose, float[] params,
                                                float lifetime, float pulse, int group)
    {
        return holderFor(ctx, definition, at, pose, params, lifetime, pulse, group, Sweep.NONE, definition.carry());
    }

    public static Holder<EntityStore> holderFor(AbilityContext ctx, ConstructEntityDefinition definition,
                                                Vector3d at, Facing.Pose pose, float[] params,
                                                float lifetime, float pulse, int group, Sweep sweep, Carry.Spec carry)
    {
        Holder<EntityStore> holder = EntityStore.REGISTRY.newHolder();

        // Born facing the caster's look unless a Facing turns it: every directional verb the
        // construct runs reads its head.
        Facing.Pose facing = pose.heading() != null ? pose
            : new Facing.Pose(Aim.direction(ctx), pose.roll(), pose.tilt());

        Rotation3f look = new Rotation3f();
        Rotation3f body = new Rotation3f();
        Facing.apply(facing, look, body);
        // Also applied here (not only in the travel tick) so a construct that never moves is drawn right.
        if (definition.body().noses()) body.setPitch(look.pitch());
        definition.body().mount(body);

        holder.addComponent(TransformComponent.getComponentType(), new TransformComponent(at, body));
        holder.addComponent(HeadRotation.getComponentType(), new HeadRotation(look));
        holder.addComponent(UUIDComponent.getComponentType(), new UUIDComponent(UUID.randomUUID()));

        if (definition.body().isNetworked())
        {
            holder.addComponent(NetworkId.getComponentType(),
                new NetworkId(ctx.getStore().getExternalData().takeNextNetworkId()));
        }
        // Under the construct's params (as area/structure/reservoir below): Body.Scale is authored in
        // the construct file and reads its params.
        float[] outerStamped = ctx.stamped;
        ctx.stamped = params;
        try
        {
            definition.body().attach(holder, ctx);
        }
        finally
        {
            ctx.stamped = outerStamped;
        }

        ConstructEntity construct = new ConstructEntity();
        stampOwner(ctx, construct);
        construct.def = definition.index();
        construct.group = group;
        construct.state = (byte) definition.states().defaultIndex();
        construct.params = params;
        construct.level = ctx.getLevel();
        construct.sourceAbility = sourceAbility(ctx);
        construct.onOwnerEnd = definition.onOwnerEnd();
        // Zero means "no first tick yet", which schedules the construct's own list.
        construct.spawnTick = 0L;
        construct.pulseTicks = pulse > 0.0f ? Math.max(1, Math.round(pulse * Math.max(1, ctx.tps()))) : 0;
        construct.live(lifetime, ctx.tick(), ctx.tps());

        // Always stamped, so the construct reads $Charge from its spawner's ladder (ChargeGroups.resolve).
        construct.chargeGroup = ctx.chargeGroup();
        Carry.arm(construct, carry, construct.chargeGroup);
        Carry.handOver(ctx, holder, construct);

        holder.addComponent(ConstructEntity.getComponentType(), construct);

        AreaDefinition definedArea = definition.area();
        if (definedArea != null) holder.addComponent(Area.getComponentType(), area(ctx, definedArea, params));

        StructureDefinition definedStructure = definition.structure();
        if (definedStructure != null)
        {
            holder.addComponent(Structure.getComponentType(),
                structure(ctx, definedStructure, params, facing.heading(), sweep));
        }

        ReservoirDefinition definedReservoir = definition.reservoir();
        if (definedReservoir != null)
            holder.addComponent(Reservoir.getComponentType(), reservoir(ctx, definedReservoir, params));

        return holder;
    }

    /** Extents resolve now against the stamped params, so the area outlives the cast. */
    private static Area area(AbilityContext ctx, AreaDefinition definition, float[] params)
    {
        float[] outer = ctx.stamped;
        ctx.stamped = params;
        try
        {
            return area(ctx, definition);
        }
        finally
        {
            ctx.stamped = outer;
        }
    }

    /** An area armed from its definition, extents resolved in {@code ctx}. Shared with Enclose. */
    static Area area(AbilityContext ctx, AreaDefinition definition)
    {
        Area area = new Area();
        area.def = definition.id();
        area.shape = definition.shape();
        area.radius = Math.max(0.0f, definition.radius().get(ctx));
        area.height = definition.height() != null ? Math.max(0.0f, definition.height().get(ctx)) : area.radius;
        area.level = ctx.getLevel();
        area.arm(definition.interval().get(ctx), ctx.tick(), ctx.tps());
        return area;
    }

    /** Only the ceiling resolves here; rates are read live from the definition (see RateBand). */
    private static Reservoir reservoir(AbilityContext ctx, ReservoirDefinition definition, float[] params)
    {
        float[] outer = ctx.stamped;
        ctx.stamped = params;
        try
        {
            Reservoir tank = new Reservoir();
            tank.def = definition.id();
            tank.arm(Math.max(0.0f, definition.max().get(ctx)), ctx.tick());
            // After arm() fills it, so a paused tank still starts full.
            if (definition.startPaused()) tank.setPaused(true, ctx.tick(), ctx.tps());
            return tank;
        }
        finally
        {
            ctx.stamped = outer;
        }
    }

    /** One figure's extents (and picked block) into its flat slot. */
    private static void stampExtents(AbilityContext ctx, Structure structure, Figure figure, int slot)
    {
        structure.radii[slot] = Math.max(0.0f, figure.radius().get(ctx));
        structure.heights[slot] = figure.height() != null
            ? Math.max(0.0f, figure.height().get(ctx)) : structure.radii[slot];
        structure.lengths[slot] = figure.length() != null
            ? Math.max(0.0f, figure.length().get(ctx)) : structure.radii[slot];

        // A palette index chosen by formula, clamped into range.
        if (figure.picksBlock())
        {
            int[] palette = figure.states();
            int pick = Math.round(figure.state().get(ctx));
            structure.blocks[slot] = palette[Math.max(0, Math.min(palette.length - 1, pick))];
        }
    }

    /**
     * All extents, blocks, orientation and pacing resolve now: the build loop never evaluates a
     * formula and may resume after a restart with no caster.
     */
    private static Structure structure(AbilityContext ctx, StructureDefinition definition, float[] params,
                                       @Nullable Vector3d heading, Sweep sweep)
    {
        float[] outer = ctx.stamped;
        ctx.stamped = params;
        try
        {
            Structure structure = new Structure();
            structure.def = definition.id();
            // Figures first, then every decoration's inline figures.
            structure.radii = new float[definition.extentSlots()];
            structure.heights = new float[definition.extentSlots()];
            structure.lengths = new float[definition.extentSlots()];
            // NO_BLOCK means "the block the file names"; only palette figures overwrite it.
            structure.blocks = new int[definition.extentSlots()];
            Arrays.fill(structure.blocks, Figure.NO_BLOCK);

            // The construct's own heading, so a Facing-turned spawn builds turned. An authored
            // spawn Sweep wins over the definition's.
            boolean authoredSweep = !sweep.isInherited();
            if (definition.facesCaster() || definition.sweepsAim() || authoredSweep)
            {
                Vector3d look = heading != null ? heading : Aim.direction(ctx);
                if (definition.facesCaster()) structure.octant = Orientation.octantOf(look);
                if (authoredSweep) structure.sweep = sweep.resolve(look);
                else if (definition.sweepsAim()) structure.sweep = Orientation.sweepOf(look);
            }

            for (int i = 0; i < definition.figureCount(); i++) {
                stampExtents(ctx, structure, definition.figure(i), i);
            }

            for (int d = 0; d < definition.decorationCount(); d++)
            {
                Figure[] inline = definition.decoration(d).figures();
                int base = definition.decorFigureBase(d);
                for (int j = 0; j < inline.length; j++) stampExtents(ctx, structure, inline[j], base + j);
            }

            structure.perTick = StructureSystems.pace(definition, structure,
                definition.buildSeconds().get(ctx), ctx.tps());
            // Now, since the params are gone by the time the collapse begins.
            structure.clearSeconds = Math.max(0.0f, definition.clearSeconds().get(ctx));
            return structure;
        }
        finally
        {
            ctx.stamped = outer;
        }
    }

    /**
     * The owner is never a construct: a nested spawn copies its spawner's owner, UUID,
     * {@code ownerSeen} and {@code ownerCastId}. Pointing at the parent would break
     * {@code Construct.IsOwner}, kill children via {@link ConstructEntity#onOwnerEnd} when a
     * split-on-impact ends the parent, and misroute experience. {@code ownerSeen} is copied, not set,
     * so a child of an offline owner does not end itself. The spawn group is not hoisted: a cap on a
     * construct's own spawn counts that construct's children.
     */
    private static void stampOwner(AbilityContext ctx, ConstructEntity construct)
    {
        ConstructEntity spawner = ctx.getComponent(ctx.getCasterRef(), ConstructEntity.getComponentType());
        if (spawner != null)
        {
            construct.owner = spawner.owner;
            construct.ownerUuid = spawner.ownerUuid;
            construct.ownerSeen = spawner.ownerSeen;
            construct.ownerCastId = spawner.ownerCastId;
            return;
        }

        construct.owner = ctx.getCasterRef();
        // The UUID finds the owner again after a restart.
        UUIDComponent ownerId = ctx.getComponent(ctx.getCasterRef(), UUIDComponent.getComponentType());
        construct.ownerUuid = ownerId != null ? ownerId.getUuid() : null;
        construct.ownerSeen = true;
        construct.ownerCastId = ctx.cast().castId;
    }

    /**
     * The ability its hits pay experience into: inherited through construct chains, else the running
     * program's id, else empty (earns nothing).
     */
    private static AbilityKey sourceAbility(AbilityContext ctx)
    {
        ConstructEntity spawner = ctx.getComponent(ctx.getCasterRef(), ConstructEntity.getComponentType());
        if (spawner != null) return spawner.sourceAbility;

        return ctx.program() != null ? ctx.program().key() : AbilityKey.NONE;
    }
}
