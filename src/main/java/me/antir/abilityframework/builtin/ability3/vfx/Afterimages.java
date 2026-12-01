package me.antir.abilityframework.builtin.ability3.vfx;

import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.protocol.AnimationSlot;
import com.hypixel.hytale.protocol.EquipmentUpdate;
import com.hypixel.hytale.protocol.MovementStates;
import com.hypixel.hytale.server.core.asset.type.entityeffect.config.EntityEffect;
import com.hypixel.hytale.server.core.asset.type.model.config.Model;
import com.hypixel.hytale.server.core.entity.AnimationUtils;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.entity.effect.EffectControllerComponent;
import com.hypixel.hytale.server.core.entity.movement.MovementStatesComponent;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.InventoryUtils;
import com.hypixel.hytale.server.core.modules.entity.component.ActiveAnimationComponent;
import com.hypixel.hytale.server.core.modules.entity.component.BoundingBox;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.Intangible;
import com.hypixel.hytale.server.core.modules.entity.component.ModelComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.player.PlayerSettings;
import com.hypixel.hytale.server.core.modules.entity.player.PlayerSkinComponent;
import com.hypixel.hytale.server.core.modules.entity.tracker.EntityTrackerSystems;
import com.hypixel.hytale.server.core.modules.entity.tracker.NetworkId;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.core.WheelTask;
import me.antir.abilityframework.builtin.ability3.component.resource.AbilityScheduler;
import org.joml.Vector3d;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Velocity-scaled afterimage ("Zanzoken") trail: while active, spawns a passive husk copy of
 * the player (model + skin + current-animation pose + equipment) at intervals that shorten the
 * faster the player moves, each husk dissolving out via the {@code Aaf_Echo} effect.
 *
 * <p>The husk is built component-by-component, NOT cloned — {@code Store.copyEntity} NPEs on a
 * live player (a player/session component has no clone codec). Copying just the visual layer
 * lets the entity tracker render it as a copy of the player (see {@link #spawnHusk}). Speed is
 * measured from the player's position delta between beats (no dependency on a server-side
 * velocity for players), so emission gates on real movement.
 *
 * <p>LIMITATION: the echo plays the player's <em>current animation</em> (run/swing/...) rather
 * than default idle, but it cannot be frozen on the exact frame — the engine's {@code
 * PlayAnimation} packet carries no time offset, so playback timing is client-driven. The echo
 * therefore replays the animation from its start over its short life.
 */
public final class Afterimages
{
    /** Entity effect that drives the {@code Aaf_Dissolve} ModelVFX on each husk. */
    static final String ECHO_EFFECT = "Aaf_Echo";
    /** Interval at/below {@link #MIN_SPEED} (and the cap on the velocity-scaled interval). */
    public static final float BASE_PERIOD_SECONDS = 0.5f;
    /** Interval at/above {@link #REFERENCE_SPEED} — the densest the trail gets. */
    public static final float MIN_PERIOD_SECONDS = 0.15f;
    /** Below this speed (blocks/s) no echoes spawn — gates out standing still and micro-jitter. */
    public static final float MIN_SPEED = 2.5f;
    /** Speed (blocks/s, ~sprint) at which the interval bottoms out at {@link #MIN_PERIOD_SECONDS}. */
    public static final float REFERENCE_SPEED = 6.0f;
    /** Default seconds each echo dissolves+despawns over (matches the {@code Aaf_Echo} duration). */
    public static final float DEFAULT_LIFETIME_SECONDS = 0.8f;
    /**
     * Ticks to wait before pushing equipment / re-asserting animation onto a fresh husk: the
     * tracker must have made it visible (sent the spawn) first, else the per-viewer queueUpdate
     * has nothing to attach to.
     */
    static final int APPLY_DELAY_TICKS = 2;

    private static final AtomicInteger SEQ = new AtomicInteger();
    private static final Map<UUID, Active> ACTIVE = new ConcurrentHashMap<>();

    private Afterimages()
    {
    }

    /** One player's live trail: generation guard + last-sample for speed measurement. */
    private static final class Active
    {
        final int generation;
        final float lifetimeSeconds;
        final Vector3d lastPos = new Vector3d();
        long lastTick;
        boolean hasLast;

        Active(int generation, float lifetimeSeconds)
        {
            this.generation = generation;
            this.lifetimeSeconds = lifetimeSeconds;
        }
    }

    public static boolean isActive(UUID uuid)
    {
        return ACTIVE.containsKey(uuid);
    }

    /**
     * Starts (or restarts) the trail on {@code ref}, keyed by the entity's stable {@code uuid}.
     * The first beat only samples position (no speed known yet); echoes begin once the player
     * is moving. Returns false only if the scheduler resource is unavailable.
     */
    public static boolean start(Store<EntityStore> store, long tick, Ref<EntityStore> ref, UUID uuid, float lifetimeSeconds)
    {
        AbilityScheduler scheduler = store.getResource(AbilityScheduler.getResourceType());
        if (scheduler == null) return false;

        int generation = SEQ.incrementAndGet();
        ACTIVE.put(uuid, new Active(generation, lifetimeSeconds));
        scheduler.scheduleIn(tick, basePeriodTicks(store), new EmitTask(ref, uuid, generation));
        return true;
    }

    /** Stops the trail; in-flight echoes finish dissolving on their own. */
    public static boolean stop(UUID uuid)
    {
        return ACTIVE.remove(uuid) != null;
    }

    private static int basePeriodTicks(ComponentAccessor<EntityStore> accessor)
    {
        return Math.max(1, Math.round(BASE_PERIOD_SECONDS * accessor.getExternalData().getWorld().getTps()));
    }

    /** Velocity-scaled interval: BASE at MIN_SPEED, lerping down to MIN_PERIOD at REFERENCE_SPEED. */
    private static int periodTicksForSpeed(float speed, int tps)
    {
        float t = (speed - MIN_SPEED) / (REFERENCE_SPEED - MIN_SPEED);
        t = Math.max(0.0f, Math.min(1.0f, t));
        float seconds = BASE_PERIOD_SECONDS + (MIN_PERIOD_SECONDS - BASE_PERIOD_SECONDS) * t;
        return Math.max(1, Math.round(seconds * tps));
    }

    /**
     * Builds and spawns one passive husk copying the player's visual layer at their current pose,
     * applies the dissolve effect, and schedules its despawn plus a deferred equipment/animation
     * push (the husk must be visible before per-viewer updates can attach). Works through a
     * {@link ComponentAccessor} so it is callable from a command (Store, immediate) or from inside
     * the tick (CommandBuffer, deferred). Returns the spawned ref, or null if the player has no
     * transform/model.
     */
    public static Ref<EntityStore> spawnHusk(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> player, float lifetimeSeconds, long tick)
    {
        TransformComponent transform = accessor.getComponent(player, TransformComponent.getComponentType());
        ModelComponent model = accessor.getComponent(player, ModelComponent.getComponentType());
        if (transform == null || model == null) return null;

        Holder<EntityStore> husk = EntityStore.REGISTRY.newHolder();
        husk.addComponent(TransformComponent.getComponentType(),
            new TransformComponent(new Vector3d(transform.getPosition()), new Rotation3f(transform.getRotation())));
        HeadRotation head = accessor.getComponent(player, HeadRotation.getComponentType());
        if (head != null) husk.addComponent(HeadRotation.getComponentType(), new HeadRotation(head.getRotation()));
        husk.addComponent(UUIDComponent.getComponentType(), new UUIDComponent(UUID.randomUUID()));
        husk.addComponent(NetworkId.getComponentType(), new NetworkId(accessor.getExternalData().takeNextNetworkId()));

        // Model carries the player shape/gradient/attachments; skin carries the textures/colours.
        // Models are effectively immutable, so sharing the instance is safe (engine clone() does too).
        husk.addComponent(ModelComponent.getComponentType(), new ModelComponent(model.getModel()));
        if (model.getModel().getBoundingBox() != null)
            husk.addComponent(BoundingBox.getComponentType(), new BoundingBox(model.getModel().getBoundingBox()));
        PlayerSkinComponent skin = accessor.getComponent(player, PlayerSkinComponent.getComponentType());
        if (skin != null) husk.addComponent(PlayerSkinComponent.getComponentType(), new PlayerSkinComponent(skin.getPlayerSkin()));
        // Keep the echo out of the spatial index / collision — it is pure VFX, never hit-tested.
        husk.addComponent(Intangible.getComponentType(), Intangible.INSTANCE);

        // Pose the echo. The Movement (locomotion) slot is NOT written server-side for players —
        // a player's own client infers run/walk/idle from its movement — so a still husk would
        // default to idle. A husk is a non-player entity, whose Movement slot IS server-authoritative
        // (the same slot NPCs drive), so we set it explicitly from the player's MovementStates and
        // keep any Action/Emote slots the player has (a swing/cast in progress). Frame-exact sync
        // is impossible (PlayAnimation carries no time offset) — the clip plays from its start.
        ActiveAnimationComponent playerAnim = accessor.getComponent(player, ActiveAnimationComponent.getComponentType());
        String[] animSnapshot = playerAnim != null
            ? playerAnim.getActiveAnimations().clone()
            : new String[AnimationSlot.VALUES.length];
        MovementStatesComponent statesComp = accessor.getComponent(player, MovementStatesComponent.getComponentType());
        String moveAnim = pickLocomotionAnim(model.getModel(), statesComp != null ? statesComp.getMovementStates() : null);
        if (moveAnim != null) animSnapshot[AnimationSlot.Movement.ordinal()] = moveAnim;
        husk.addComponent(ActiveAnimationComponent.getComponentType(), new ActiveAnimationComponent(animSnapshot));

        // Hold the controller instance directly: in a CommandBuffer the deferred add won't show
        // through getComponent until flush, so we can't fetch it back — but addEffect only records
        // into this instance (Aaf_Echo has no apply conditions / model change), so it works pre-flush.
        EffectControllerComponent controller = new EffectControllerComponent();
        husk.addComponent(EffectControllerComponent.getComponentType(), controller);
        husk.ensureComponent(EntityStore.REGISTRY.getNonSerializedComponentType());

        Ref<EntityStore> clone = accessor.addEntity(husk, AddReason.SPAWN);
        if (clone == null) return null;

        EntityEffect echo = echoEffect();
        if (echo != null && clone.isValid()) controller.addEffect(clone, echo, accessor);

        AbilityScheduler scheduler = accessor.getResource(AbilityScheduler.getResourceType());
        if (scheduler != null)
        {
            int lifeTicks = Math.max(1, Math.round(lifetimeSeconds * accessor.getExternalData().getWorld().getTps()));
            scheduler.scheduleIn(tick, lifeTicks, (s, cb, t) ->
            {
                if (clone.isValid()) cb.removeEntity(clone, RemoveReason.REMOVE);
            });

            // Equipment has no auto newly-visible networking, so capture the player's gear now and
            // push it (plus a re-assert of the animation) once the husk is visible to its viewers.
            EquipmentUpdate equip = buildEquipment(accessor, player);
            String[] anims = animSnapshot;
            scheduler.scheduleIn(tick, APPLY_DELAY_TICKS, (s, cb, t) -> applyDeferred(cb, clone, equip, anims));
        }
        return clone;
    }

    /** Snapshot of the player's rendered equipment (armour + both hands). */
    private static EquipmentUpdate buildEquipment(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> player)
    {
        InventoryComponent.Armor armor = accessor.getComponent(player, InventoryComponent.Armor.getComponentType());
        InventoryComponent.Utility utility = accessor.getComponent(player, InventoryComponent.Utility.getComponentType());
        PlayerSettings settings = accessor.getComponent(player, PlayerSettings.getComponentType());
        return InventoryUtils.createEquipmentUpdate(player, accessor, settings, armor, utility);
    }

    /**
     * Pushes the captured equipment to the husk's viewers (the engine's own per-viewer update
     * queue — it handles spawn ordering) and re-plays the snapshot animations so the still husk
     * holds the right pose instead of blending to idle.
     */
    private static void applyDeferred(CommandBuffer<EntityStore> cb, Ref<EntityStore> husk, EquipmentUpdate equip, String[] anims)
    {
        if (husk == null || !husk.isValid()) return;

        if (equip != null)
        {
            EntityTrackerSystems.Visible visible = cb.getComponent(husk, EntityTrackerSystems.Visible.getComponentType());
            if (visible != null)
            {
                for (EntityTrackerSystems.EntityViewer viewer : visible.visibleTo.values())
                    if (viewer.visible.contains(husk)) viewer.queueUpdate(husk, equip);
            }
        }

        if (anims != null)
        {
            for (AnimationSlot slot : AnimationSlot.VALUES)
            {
                String animId = anims[slot.ordinal()];
                if (animId != null) AnimationUtils.playAnimation(husk, slot, animId, false, cb);
            }
        }
    }

    /** Looks up the {@link #ECHO_EFFECT} entity effect asset by id, or null if it isn't loaded. */
    private static EntityEffect echoEffect()
    {
        IndexedLookupTableAssetMap<String, EntityEffect> map = EntityEffect.getAssetMap();
        int index = map.getIndex(ECHO_EFFECT);
        return index == Integer.MIN_VALUE ? null : map.getAsset(index);
    }

    /**
     * Maps the player's current {@link MovementStates} to a locomotion animation id (the standard
     * humanoid ids — see {@code MovementState}), falling back through related ids to one the model
     * actually defines. Returns null if the model has none of them.
     */
    private static String pickLocomotionAnim(Model model, MovementStates s)
    {
        if (s == null) return firstPresent(model, "Idle");
        if (s.sprinting) return firstPresent(model, "Sprinting", "Running", "Walking", "Idle");
        if (s.running) return firstPresent(model, "Running", "Sprinting", "Walking", "Idle");
        if (s.walking) return firstPresent(model, "Walking", "Running", "Idle");
        if (s.gliding || s.flying) return firstPresent(model, "Flying", "Falling", "Idle");
        if (s.climbing) return firstPresent(model, "Climbing", "Idle");
        if (s.jumping) return firstPresent(model, "Jumping", "Idle");
        if (s.falling || s.fallingFar) return firstPresent(model, "Falling", "Idle");
        if (s.crouching || s.forcedCrouching) return firstPresent(model, "Crouching", "Idle");
        return firstPresent(model, "Idle");
    }

    /** First of {@code ids} that the model's animation set defines, or null. */
    private static String firstPresent(Model model, String... ids)
    {
        for (String id : ids)
            if (model.getAnimationSetMap().containsKey(id)) return id;
        return null;
    }

    /** Samples speed from position delta, emits an echo when moving, and reschedules itself. */
    private static final class EmitTask implements WheelTask
    {
        private final Ref<EntityStore> ref;
        private final UUID uuid;
        private final int generation;

        EmitTask(Ref<EntityStore> ref, UUID uuid, int generation)
        {
            this.ref = ref;
            this.uuid = uuid;
            this.generation = generation;
        }

        @Override
        public void run(Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer, long tick)
        {
            Active active = ACTIVE.get(uuid);
            if (active == null || active.generation != generation) return;
            if (ref == null || !ref.isValid())
            {
                ACTIVE.remove(uuid);
                return;
            }

            int tps = commandBuffer.getExternalData().getWorld().getTps();
            TransformComponent transform = commandBuffer.getComponent(ref, TransformComponent.getComponentType());
            Vector3d pos = transform != null ? new Vector3d(transform.getPosition()) : null;

            float speed = 0.0f;
            if (pos != null && active.hasLast)
            {
                double seconds = Math.max(1L, tick - active.lastTick) / (double) tps;
                speed = (float) (pos.distance(active.lastPos) / seconds);
            }
            if (pos != null)
            {
                active.lastPos.set(pos);
                active.lastTick = tick;
                active.hasLast = true;
            }

            int nextPeriod;
            if (speed >= MIN_SPEED)
            {
                spawnHusk(commandBuffer, ref, active.lifetimeSeconds, tick);
                nextPeriod = periodTicksForSpeed(speed, tps);
            }
            else
            {
                nextPeriod = Math.max(1, Math.round(BASE_PERIOD_SECONDS * tps));
            }

            AbilityScheduler scheduler = commandBuffer.getResource(AbilityScheduler.getResourceType());
            if (scheduler != null) scheduler.scheduleIn(tick, nextPeriod, this);
        }
    }
}
