package me.antir.abilityframework.builtin.ability3.core.spawn;

import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.shape.Box;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.asset.type.model.config.Model;
import com.hypixel.hytale.server.core.asset.type.model.config.ModelAsset;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.modules.entity.component.BoundingBox;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.Intangible;
import com.hypixel.hytale.server.core.modules.entity.component.ModelComponent;
import com.hypixel.hytale.server.core.modules.entity.component.PersistentModel;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.tracker.NetworkId;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.component.construct.BehaviorRegistry;
import me.antir.abilityframework.builtin.ability3.component.construct.Construct;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.ConstructBehavior;
import me.antir.abilityframework.builtin.ability3.component.AbilityData;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.LaunchIntent;
import me.antir.abilityframework.builtin.ability3.component.construct.behaviors.SummonTracker;
import me.antir.abilityframework.builtin.ability3.core.program.ConstructProgram;
import me.antir.abilityframework.data.XorShiftRandom;
import me.antir.abilityframework.builtin.ability3.component.resource.PendingComponents;
import org.joml.Vector3d;

import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * The one place a construct entity is built (design doc 8.8). Every spawn site — SpawnConstruct,
 * Volley, WeightedVolley, the bench — used to assemble its own holder, and they drifted: the volleys
 * never set {@link Construct#assetId}, so {@code ConstructSystems.BuilderSystem} skipped their asset
 * makeup entirely (no Area, no Reservoir, no Data defaults, no OnHitBy) and they had to re-implement
 * the projectile install by hand.
 *
 * <p>Here a spawn is: the base entity, the provenance tag, the model, and whatever per-cast extras
 * the caller supplies. Everything the ASSET declares — behaviors, makeup, lifetime, and (through the
 * Projectile behavior's attach hook) flight — lands in BuilderSystem when the holder enters the
 * store. So "spawn a projectile" is just "spawn a construct that declares a Projectile behavior, and
 * leave a {@link LaunchIntent} on it".
 */
public final class ConstructSpawner
{
    private static final ConstructBehavior[] NO_BEHAVIORS = new ConstructBehavior[0];

    private ConstructSpawner() {}

    /** Everything a construct spawn needs that its {@link ConstructProgram} doesn't already say. */
    public static final class Request
    {
        /** The construct asset; null for the legacy asset-less inline spawn (SpawnConstruct's own fields). */
        public ConstructProgram program;
        public Vector3d position = new Vector3d();

        // ---- provenance -------------------------------------------------------------------
        public UUID ownerUuid;
        public String abilityId = "";
        public String group = "";
        public int level = 1;
        public float chargeFraction = 1.0f;
        public int chargeLevel = 1;
        public long castId;
        public int rngSeed;
        public float leashRange;
        public String ownerLostPolicy;
        /** Grace period the Desummon policy waits after the owner is lost; 0 = leave with them. */
        public float ownerLostDelaySeconds;
        public UUID parentUuid;
        public String parentLostPolicy;

        // ---- visuals ----------------------------------------------------------------------
        /** Overrides the program's model pool entirely when set. */
        public ModelAsset modelOverride;
        /** Absolute render scale for {@link #modelOverride}; ignored for pool draws. */
        public float overrideScale = 1.0f;
        /** Draws the per-spawn model + scale from the program's pool; required when the program has one. */
        public XorShiftRandom modelRng;

        /** Bench only: no spawn packet for 10k entities, and stay out of the entity spatial index. */
        public boolean networkId = true;
        public boolean intangible;

        // ---- per-cast extras ---------------------------------------------------------------
        /** Behaviors the CAST adds on top of the asset's; BuilderSystem prepends the asset's own. */
        public ConstructBehavior[] extraBehaviors = NO_BEHAVIORS;
        /** AbilityData seed (Capture bindings, inline Data). Asset defaults fill only absent keys. */
        public Map<String, Double> data = Map.of();
        /** Non-null makes a Projectile-behaviour construct fly; consumed by the behavior's attach hook. */
        public LaunchIntent launch;
        /** Last look at the holder before it enters the store (inline Area/Reservoir/lifetime). */
        public Consumer<Holder<EntityStore>> decorate;

        public Request program(ConstructProgram program) { this.program = program; return this; }
        public Request at(Vector3d position) { this.position.set(position); return this; }
        public Request launch(LaunchIntent launch) { this.launch = launch; return this; }
    }

    /** The new construct and the UUID it was given — a caller registering it in a SummonTracker needs both. */
    public record Spawned(Ref<EntityStore> ref, UUID uuid) {}

    /**
     * {@link #spawn} plus the owner-side ledger registration every projectile/volley spawn does:
     * the construct lands in the caster's {@link SummonTracker} under {@code group} so caps,
     * group ops and owner-death policies see it.
     */
    public static Spawned spawnTracked(Store<EntityStore> store, CommandBuffer<EntityStore> commands,
                                       Ref<EntityStore> caster, Request request, String group)
    {
        Spawned spawned = spawn(commands, request);
        if (caster != null && caster.isValid())
        {
            SummonTracker tracker = PendingComponents.ensure(store, commands, caster, SummonTracker.getComponentType());
            tracker.add(spawned.uuid(), group);
        }
        return spawned;
    }

    /**
     * The shared projectile launch point: the entity's eye position (feet plus model eye height) —
     * SpawnConstruct, Volley and WeightedVolley all aim from here. Null if the entity has no transform.
     */
    public static Vector3d launchPosition(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> entity)
    {
        TransformComponent transform = accessor.getComponent(entity, TransformComponent.getComponentType());
        if (transform == null) return null;

        Vector3d position = new Vector3d(transform.getPosition());
        ModelComponent model = accessor.getComponent(entity, ModelComponent.getComponentType());
        if (model != null) position.add(0.0, model.getModel().getEyeHeight(entity, accessor), 0.0);
        return position;
    }

    /**
     * Builds and adds the construct entity.
     *
     * <p>Works through {@link ComponentAccessor} so it serves both the command path (a Store,
     * immediate, outside processing) and the tick path (a CommandBuffer, deferred) — store-level
     * adds throw "Store is currently processing!" from system context. The UUID comes back with the
     * ref because a deferred add hasn't flushed yet, so it can't be read off the entity.
     */
    public static Spawned spawn(ComponentAccessor<EntityStore> accessor, Request request)
    {
        Holder<EntityStore> holder = EntityStore.REGISTRY.newHolder();
        Rotation3f rotation = new Rotation3f();
        holder.addComponent(TransformComponent.getComponentType(),
            new TransformComponent(new Vector3d(request.position), rotation));
        holder.addComponent(HeadRotation.getComponentType(), new HeadRotation(rotation));
        UUID uuid = UUID.randomUUID();
        holder.addComponent(UUIDComponent.getComponentType(), new UUIDComponent(uuid));
        if (request.networkId)
            holder.addComponent(NetworkId.getComponentType(), new NetworkId(accessor.getExternalData().takeNextNetworkId()));
        if (request.intangible) holder.addComponent(Intangible.getComponentType(), Intangible.INSTANCE);

        attachModel(holder, request);

        // Per-cast behaviors go on as their own components; BuilderSystem then adds the asset's own
        // for any type not already here, so a per-cast behavior wins over the asset's on conflict.
        for (ConstructBehavior behavior : request.extraBehaviors) BehaviorRegistry.attach(holder, behavior);

        // Every construct gets a AbilityData up front: deferred command-buffer adds don't show through
        // getComponent until the flush, so two SetData/ModifyData keys in ONE action list would both
        // queue an add and crash the world thread ("Entity already contains component type").
        holder.addComponent(AbilityData.getComponentType(),
            request.data.isEmpty() ? new AbilityData() : AbilityData.of(request.data));

        if (request.launch != null) holder.addComponent(LaunchIntent.getComponentType(), request.launch);

        holder.addComponent(Construct.getComponentType(), tag(request, uuid));
        // Constructs are session-scoped in this phase; persistence is a later opt-in.
        holder.ensureComponent(EntityStore.REGISTRY.getNonSerializedComponentType());

        if (request.decorate != null) request.decorate.accept(holder);

        return new Spawned(accessor.addEntity(holder, AddReason.SPAWN), uuid);
    }

    /**
     * An explicit override wins; otherwise a construct with a model pool draws one per spawn (visual
     * variety, e.g. Dagon's varied fish) at its own resolved scale. A model-less construct that opted
     * into a HitBox gets a centred cube instead — a model normally supplies the box that puts an
     * entity into the tangible tree, and without one a ray/scan could never target it.
     */
    private static void attachModel(Holder<EntityStore> holder, Request request)
    {
        ModelAsset asset = request.modelOverride;
        float scale = request.overrideScale;
        if (asset == null && request.program != null && request.program.hasModel() && request.modelRng != null)
        {
            ConstructProgram.ResolvedModel resolved = request.program.resolveModel(request.modelRng);
            if (resolved.model() != null) asset = ModelAsset.getAssetMap().getAsset(resolved.model());
            scale = resolved.scale();
        }

        if (asset != null)
        {
            Model model = Model.createScaledModel(asset, scale);
            holder.addComponent(ModelComponent.getComponentType(), new ModelComponent(model));
            holder.addComponent(PersistentModel.getComponentType(), new PersistentModel(model.toReference()));
            if (model.getBoundingBox() != null)
                holder.addComponent(BoundingBox.getComponentType(), new BoundingBox(model.getBoundingBox()));
            return;
        }
        if (request.program != null && request.program.hitBox > 0.0f)
        {
            float h = request.program.hitBox;
            holder.addComponent(BoundingBox.getComponentType(), new BoundingBox(new Box(-h, -h, -h, h, h, h)));
        }
    }

    private static Construct tag(Request request, UUID uuid)
    {
        Construct tag = new Construct();
        tag.ownerUuid = request.ownerUuid;
        // The asset link BuilderSystem needs to apply behaviors, makeup and lifecycle. Every spawn
        // path sets it; an empty id is the asset-less inline spawn.
        tag.assetId = request.program != null ? request.program.id : "";
        tag.abilityId = request.abilityId;
        tag.group = request.group;
        tag.casterLevelAtSpawn = request.level;
        // Carry the cast's charge onto the construct so its own actions/calculators can scale (cut
        // size, damage) by how hard it was charged — chargeAtSpawn otherwise defaults to full, so an
        // uncharged tap would read as a full-power slash.
        tag.chargeAtSpawn = request.chargeFraction;
        tag.chargeLevelAtSpawn = request.chargeLevel;
        tag.castId = request.castId;
        tag.rngSeed = request.rngSeed;
        tag.leashRange = request.leashRange;
        if (request.ownerLostPolicy != null) tag.ownerLostPolicy = request.ownerLostPolicy;
        tag.ownerLostDelaySeconds = Math.max(0.0f, request.ownerLostDelaySeconds);
        if (request.parentUuid != null)
        {
            tag.parentUuid = request.parentUuid;
            tag.parentLostPolicy = request.parentLostPolicy;
        }
        return tag;
    }
}
