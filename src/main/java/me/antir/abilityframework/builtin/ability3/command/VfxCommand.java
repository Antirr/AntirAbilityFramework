package me.antir.abilityframework.builtin.ability3.command;

import com.hypixel.hytale.assetstore.map.IndexedLookupTableAssetMap;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.Color;
import com.hypixel.hytale.protocol.EntityPart;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.asset.type.entityeffect.config.EntityEffect;
import com.hypixel.hytale.server.core.asset.type.particle.config.ParticleSystem;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.arguments.system.DefaultArg;
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractCommandCollection;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.entity.effect.EffectControllerComponent;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.teleport.Teleport;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.ParticleUtil;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.vfx.Afterimages;
import me.antir.abilityframework.builtin.ability3.vfx.Auras;
import me.antir.abilityframework.builtin.ability3.core.vfx.ParticleColors;
import me.antir.abilityframework.builtin.ability3.core.vfx.Vfx;
import org.joml.Vector3d;

import java.util.UUID;

/**
 * /aaf vfx spawn|aura|stop — drive custom particle effects straight from a command (no
 * interaction/ability asset needed). {@code spawn} fires a one-shot world-space system at
 * the player; {@code aura} attaches a toggleable, continuously re-emitted model aura
 * (default the white flamy base, recolourable via the tint arg); {@code stop} ends it.
 */
public class VfxCommand extends AbstractCommandCollection
{
    static final String DEFAULT_AURA = "Aaf_Aura_Flame_White";
    /** Cap a one-shot world spawn so an infinite (looping) aura system self-cleans instead of lingering. */
    static final float SPAWN_MAX_DURATION = 10f;
    /** Ki charging aura derived from dragon-cube-o's {@code Ki_Blue} system (sparks removed, made tintable). */
    static final String CHARGE_AURA = "Aaf_Ki_Charge";
    /** Default aura scale (dragon-cube-o used 6 on the whole entity; toned down here, overridable per-cast). */
    static final float CHARGE_SCALE = 3f;
    /** Default tint — the flame texture is grayscale, so this drives the colour; cyan reproduces the original ki. */
    static final String CHARGE_COLOR = "cyan";
    /** Entity effect that drives the {@code Aaf_Dissolve} ModelVFX (afterimage clone + self flash). */
    static final String ECHO_EFFECT = "Aaf_Echo";
    /** Default blink distance for {@code /aaf vfx flash}. */
    static final float BLINK_DISTANCE = 6f;
    /** Charge re-emit cadence — 0.5s so refreshes are frequent/small and blend (1s re-emit beat read as pulsing). */
    static final float CHARGE_PERIOD_SECONDS = 0.5f;

    public VfxCommand()
    {
        super("vfx", "Spawn and attach custom particle effects");
        this.addSubCommand(new SpawnCommand());
        this.addSubCommand(new AuraCommand());
        this.addSubCommand(new ChargeCommand());
        this.addSubCommand(new AfterimageCommand());
        this.addSubCommand(new FlashCommand());
        this.addSubCommand(new StopCommand());
    }

    /** Looks up the {@link #ECHO_EFFECT} entity effect asset by id, or null if it isn't loaded. */
    private static EntityEffect echoEffect()
    {
        IndexedLookupTableAssetMap<String, EntityEffect> map = EntityEffect.getAssetMap();
        int index = map.getIndex(ECHO_EFFECT);
        return index == Integer.MIN_VALUE ? null : map.getAsset(index);
    }

    private static UUID uuidOf(Store<EntityStore> store, Ref<EntityStore> ref)
    {
        UUIDComponent uc = store.getComponent(ref, UUIDComponent.getComponentType());
        return uc != null ? uc.getUuid() : null;
    }

    /** /aaf vfx spawn &lt;system&gt; [scale] [color] — one-shot world-space spawn at the player. */
    public static class SpawnCommand extends AbstractPlayerCommand
    {
        private final RequiredArg<ParticleSystem> systemArg =
            this.withRequiredArg("system", "Particle system id (validated against loaded systems)", ArgTypes.PARTICLE_SYSTEM);
        private final DefaultArg<Float> scaleArg =
            this.withDefaultArg("scale", "Scale (default 1.0)", ArgTypes.FLOAT, 1.0f, "1.0");
        private final DefaultArg<String> colorArg =
            this.withDefaultArg("color", "Hex tint #RRGGBB or preset (default white)", ArgTypes.STRING, "white", "white");

        public SpawnCommand()
        {
            super("spawn", "Spawn a particle system in the world at your position");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            TransformComponent transform = store.getComponent(ref, TransformComponent.getComponentType());
            if (transform == null) {
                context.sendMessage(Message.raw("No transform on you — cannot place the effect."));
                return;
            }
            String system = systemArg.get(context).getId();
            Color color = ParticleColors.parse(colorArg.get(context));
            Vector3d pos = new Vector3d(transform.getPosition());
            Vfx.spawnWorld(store, null, pos, system, 0f, 0f, 0f, scaleArg.get(context), color, SPAWN_MAX_DURATION,
                ParticleUtil.DEFAULT_PARTICLE_DISTANCE);
            context.sendMessage(Message.raw("Spawned " + system
                + (color != null ? " (tinted " + colorArg.get(context) + ")" : "")));
        }
    }

    /** /aaf vfx aura [system] [bone] [scale] [color] — start a toggleable model-attached aura. */
    public static class AuraCommand extends AbstractPlayerCommand
    {
        private final DefaultArg<String> systemArg =
            this.withDefaultArg("system", "Aura system id (default the white flame base)", ArgTypes.STRING, DEFAULT_AURA, DEFAULT_AURA);
        private final DefaultArg<String> boneArg =
            this.withDefaultArg("bone", "Model bone to mount on (default whole body)", ArgTypes.STRING, "", "whole body");
        private final DefaultArg<Float> scaleArg =
            this.withDefaultArg("scale", "Scale (default 1.0)", ArgTypes.FLOAT, 1.0f, "1.0");
        private final DefaultArg<String> colorArg =
            this.withDefaultArg("color", "Hex tint #RRGGBB or preset (default white)", ArgTypes.STRING, "white", "white");

        public AuraCommand()
        {
            super("aura", "Attach a continuous, toggleable particle aura to yourself");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            UUID uuid = uuidOf(store, ref);
            if (uuid == null) {
                context.sendMessage(Message.raw("No stable id on you — cannot track the aura."));
                return;
            }

            Auras.Spec spec = new Auras.Spec();
            spec.systemId = systemArg.get(context);
            spec.bone = boneArg.get(context);
            spec.part = EntityPart.Self;
            spec.color = ParticleColors.parse(colorArg.get(context));
            spec.scale = scaleArg.get(context);
            spec.periodTicks = Math.max(1, Math.round(Auras.DEFAULT_PERIOD_SECONDS * world.getTps()));

            if (Auras.start(store, world.getTick(), ref, uuid, spec)) {
                String where = spec.bone == null || spec.bone.isEmpty() ? "whole body" : "bone " + spec.bone;
                context.sendMessage(Message.raw("Aura on (" + spec.systemId + ", " + where
                    + (spec.color != null ? ", tinted " + colorArg.get(context) : "")
                    + ") — /aaf vfx stop to end"));
            } else {
                context.sendMessage(Message.raw("Could not start the aura (scheduler unavailable)."));
            }
        }
    }

    /**
     * /aaf vfx charge [color] [scale] — start (or recolour/resize) the ki charging aura, derived from
     * dragon-cube-o's {@code Ki_Blue} system. The original wired it through an item interaction
     * ({@code Ki_Charger_Charge}: {@code Particles[{SystemId:Ki_Blue, TargetEntityPart:Entity, Scale:6}]});
     * here the same model-attached system is driven straight from a command via {@link Auras}.
     *
     * <p>The flame texture is grayscale and the spawner carries no baked colour, so the tint fully
     * drives the hue (engine model: {@code finalColor = perParticleColor ?? tint}). The tint is always
     * non-null — an un-tinted colourless layer would render invisible — falling back to {@link #CHARGE_COLOR}.
     * Re-running while active recolours/resizes in place; {@code /aaf vfx stop} ends it.
     */
    public static class ChargeCommand extends AbstractPlayerCommand
    {
        private final DefaultArg<String> colorArg =
            this.withDefaultArg("color", "Hex tint #RRGGBB or preset (default cyan)", ArgTypes.STRING, CHARGE_COLOR, CHARGE_COLOR);
        private final DefaultArg<Float> scaleArg =
            this.withDefaultArg("scale", "Aura scale (default 3.0)", ArgTypes.FLOAT, CHARGE_SCALE, String.valueOf(CHARGE_SCALE));

        public ChargeCommand()
        {
            super("charge", "Start/recolour the ki charging aura (recreated from dragon-cube-o)");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            UUID uuid = uuidOf(store, ref);
            if (uuid == null) {
                context.sendMessage(Message.raw("No stable id on you — cannot track the aura."));
                return;
            }

            String colorSpec = colorArg.get(context);
            Color color = ParticleColors.parse(colorSpec);
            if (color == null) { // blank/invalid would leave the colourless flame invisible
                color = ParticleColors.parse(CHARGE_COLOR);
                colorSpec = CHARGE_COLOR;
            }

            Auras.Spec spec = new Auras.Spec();
            spec.systemId = CHARGE_AURA;
            spec.bone = "";
            // Self tracks the smooth local transform; Entity tracks the networked position (jittery) — see white aura.
            spec.part = EntityPart.Self;
            spec.color = color;
            spec.scale = scaleArg.get(context);
            spec.periodTicks = Math.max(1, Math.round(CHARGE_PERIOD_SECONDS * world.getTps()));

            boolean wasActive = Auras.isActive(uuid);
            if (Auras.start(store, world.getTick(), ref, uuid, spec)) {
                context.sendMessage(Message.raw((wasActive ? "Charging aura updated (" : "Charging aura on (")
                    + colorSpec + ", scale " + spec.scale + ") — /aaf vfx stop to end"));
            } else {
                context.sendMessage(Message.raw("Could not start the charging aura (scheduler unavailable)."));
            }
        }
    }

    /**
     * /aaf vfx afterimage [lifetime] — toggle a velocity-scaled afterimage ("Zanzoken") trail on
     * yourself. While active, a passive husk copy of you (model + skin + current-animation pose +
     * equipment) spawns where you stand and dissolves out via the {@code Aaf_Dissolve} ModelVFX;
     * echoes only spawn while you move, and the interval shortens the faster you go. Re-run to stop.
     *
     * <p>The husk is built component-by-component, not cloned — {@code Store.copyEntity} NPEs on a
     * live player. See {@link Afterimages} for the mechanism and the frame-exact-animation
     * limitation ({@code PlayAnimation} carries no time offset, so the echo plays from the
     * animation's start rather than freezing the exact frame). {@code lifetime} is the per-echo
     * dissolve/despawn time.
     */
    public static class AfterimageCommand extends AbstractPlayerCommand
    {
        private final DefaultArg<Float> lifetimeArg =
            this.withDefaultArg("lifetime", "Seconds each echo dissolves over (default 0.8)", ArgTypes.FLOAT,
                Afterimages.DEFAULT_LIFETIME_SECONDS, String.valueOf(Afterimages.DEFAULT_LIFETIME_SECONDS));

        public AfterimageCommand()
        {
            super("afterimage", "Toggle a velocity-scaled afterimage trail on yourself");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            UUID uuid = uuidOf(store, ref);
            if (uuid == null) {
                context.sendMessage(Message.raw("No stable id on you — cannot track the trail."));
                return;
            }

            if (Afterimages.isActive(uuid)) {
                Afterimages.stop(uuid);
                context.sendMessage(Message.raw("Afterimage trail off."));
                return;
            }

            if (Afterimages.start(store, world.getTick(), ref, uuid, lifetimeArg.get(context))) {
                context.sendMessage(Message.raw("Afterimage trail on — echoes spawn while you move "
                    + "(denser the faster you go). /aaf vfx afterimage to stop."));
            } else {
                context.sendMessage(Message.raw("Could not start the afterimage trail (scheduler unavailable)."));
            }
        }
    }

    /**
     * /aaf vfx flash [distance] — dissolve-flash your own model via the {@code Aaf_Dissolve} ModelVFX
     * and blink forward along your look direction (a teleport). Uses the engine's proper teleport flow
     * (adds a {@link Teleport} component → {@code TeleportSystems} emits the client teleport packet with
     * managed reconciliation), so the client tracks the move instead of rubber-banding.
     */
    public static class FlashCommand extends AbstractPlayerCommand
    {
        private final DefaultArg<Float> distanceArg =
            this.withDefaultArg("distance", "Blink distance in blocks (default 6)", ArgTypes.FLOAT, BLINK_DISTANCE, String.valueOf(BLINK_DISTANCE));

        public FlashCommand()
        {
            super("flash", "Dissolve-flash your model and blink forward (experimental)");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            HeadRotation head = store.getComponent(ref, HeadRotation.getComponentType());
            TransformComponent transform = store.getComponent(ref, TransformComponent.getComponentType());
            if (head == null || transform == null) {
                context.sendMessage(Message.raw("Missing transform/head rotation — cannot blink."));
                return;
            }

            EntityEffect echo = echoEffect();
            if (echo != null) {
                EffectControllerComponent controller = store.getComponent(ref, EffectControllerComponent.getComponentType());
                if (controller != null) controller.addEffect(ref, echo, store);
            }

            float distance = distanceArg.get(context);
            if (store.getComponent(ref, Teleport.getComponentType()) == null) {
                Vector3d dir = new Vector3d(head.getDirection());
                if (dir.lengthSquared() > 1.0e-6) dir.normalize();
                Vector3d dest = new Vector3d(transform.getPosition()).add(dir.mul(distance));
                store.addComponent(ref, Teleport.getComponentType(), Teleport.createForPlayer(dest, head.getRotation()));
            }

            context.sendMessage(Message.raw("Flash! Blinked " + distance + " blocks"
                + (echo == null ? " (Aaf_Echo effect not loaded — no dissolve)" : "") + "."));
        }
    }

    /** /aaf vfx stop — end the active aura. */
    public static class StopCommand extends AbstractPlayerCommand
    {
        public StopCommand()
        {
            super("stop", "Stop your active particle aura");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef, World world)
        {
            UUID uuid = uuidOf(store, ref);
            boolean stoppedAura = uuid != null && Auras.stop(uuid);
            boolean stoppedTrail = uuid != null && Afterimages.stop(uuid);
            if (stoppedAura && stoppedTrail) {
                context.sendMessage(Message.raw("Aura and afterimage trail off."));
            } else if (stoppedAura) {
                context.sendMessage(Message.raw("Aura off (fading out)."));
            } else if (stoppedTrail) {
                context.sendMessage(Message.raw("Afterimage trail off."));
            } else {
                context.sendMessage(Message.raw("No active aura or afterimage trail."));
            }
        }
    }
}
