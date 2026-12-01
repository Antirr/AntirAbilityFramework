package me.antir.abilityframework.builtin.ability7.op;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.spatial.SpatialResource;
import com.hypixel.hytale.protocol.AccumulationMode;
import com.hypixel.hytale.math.matrix.Matrix4dUtil;
import com.hypixel.hytale.protocol.Color;
import com.hypixel.hytale.protocol.DebugShape;
import com.hypixel.hytale.protocol.packets.player.DisplayDebug;
import com.hypixel.hytale.server.core.modules.debug.DebugUtils;
import com.hypixel.hytale.protocol.Direction;
import com.hypixel.hytale.protocol.EntityPart;
import com.hypixel.hytale.protocol.ModelParticle;
import com.hypixel.hytale.protocol.Position;
import com.hypixel.hytale.protocol.packets.camera.CameraShakeEffect;
import com.hypixel.hytale.protocol.packets.entities.SpawnModelParticles;
import com.hypixel.hytale.protocol.packets.world.CancelParticleSystems;
import com.hypixel.hytale.protocol.packets.world.SpawnParticleSystem;
import com.hypixel.hytale.server.core.asset.type.camera.CameraEffect;
import com.hypixel.hytale.server.core.modules.entity.EntityModule;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.tracker.NetworkId;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.ParticleUtil;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.fx.Particles;
import me.antir.abilityframework.builtin.ability.data.fx.Tint;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.Formula;
import me.antir.abilityframework.builtin.ability7.expr.Symbol;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import me.antir.abilityframework.builtin.ability7.runtime.Op;
import me.antir.abilityframework.builtin.ability7.world.BlockShape;
import org.joml.Matrix4d;
import org.joml.Vector3d;
import org.joml.Vector3f;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Packets with no world state behind them: camera shake, particles riding a model, stopping particles,
 * drawing a shape. Sent straight away, like the rest of the presentation ops.
 *
 * <p>{@code Audience}: {@code All} (default, everyone in range), {@code Self} / {@code FirstPerson}
 * (only the subject, if a player) or {@code Others} / {@code ThirdPerson} (everyone but the subject).
 * A first-person player never sees their own model, so a two-sided effect is an attached particle for
 * {@code Others} plus a world particle for {@code Self}.
 */
public final class VfxOps
{
    private VfxOps() {}

    public static final int ALL = 0, SELF = 1, OTHERS = 2;

    private static final ThreadLocal<Vector3d> POS = ThreadLocal.withInitial(Vector3d::new);

    static int audience(Linker l, @Nullable String name)
    {
        if (name == null || "All".equals(name) || "Everyone".equals(name)) return ALL;
        if ("Self".equals(name) || "FirstPerson".equals(name)) return SELF;
        if ("Others".equals(name) || "ThirdPerson".equals(name)) return OTHERS;
        l.error("Audience is All, Self (FirstPerson) or Others (ThirdPerson)");
        return ALL;
    }

    static int subject(Linker l, @Nullable String at, int fallback) {
        return at == null ? fallback : BlockShape.subject(l, at);
    }

    @Nullable
    static Color colour(Linker l, @Nullable String spec)
    {
        if (spec == null) return null;
        Color c = Tint.of(l.text(spec));
        if (c == null) l.error("'" + spec + "' is not a colour; write \"#RRGGBB\" or a registered name");
        return c;
    }

    static String particle(Linker l, @Nullable String id)
    {
        String name = l.text(id);
        if (name == null || name.isEmpty()) l.error("needs a particle system Id");
        else if (!Particles.known(name)) l.error("'" + name + "' is not a particle system");
        return name;
    }

    @FunctionalInterface
    interface Viewer
    {
        void accept(PlayerRef player, double distance);
    }

    /** Every recipient for {@code audience} around {@code centre} (or the subject alone for Self). */
    static void each(EffectContext ctx, @Nullable Ref<EntityStore> subject, int audience, @Nullable Vector3d centre, double range, Viewer out)
    {
        if (audience == SELF)
        {
            if (subject == null || !subject.isValid()) return;
            PlayerRef player = ctx.access.getComponent(subject, PlayerRef.getComponentType());
            if (player != null) out.accept(player, 0.0);
            return;
        }
        if (centre == null) return;
        SpatialResource<Ref<EntityStore>, EntityStore> players = ctx.store.getResource(EntityModule.get().getPlayerSpatialResourceType());
        List<Ref<EntityStore>> nearby = SpatialResource.getThreadLocalReferenceList();
        players.getSpatialStructure().collect(centre, range > 0 ? range : ParticleUtil.DEFAULT_PARTICLE_DISTANCE, nearby);
        int excluded = audience == OTHERS && subject != null && subject.isValid() ? subject.getIndex() : -1;
        for (int i = 0; i < nearby.size(); i++)
        {
            Ref<EntityStore> viewer = nearby.get(i);
            if (viewer == null || !viewer.isValid() || viewer.getIndex() == excluded) continue;
            PlayerRef player = ctx.access.getComponent(viewer, PlayerRef.getComponentType());
            if (player == null) continue;
            TransformComponent t = ctx.access.getComponent(viewer, TransformComponent.getComponentType());
            out.accept(player, t != null ? centre.distance(t.getPosition()) : 0.0);
        }
    }

    /** One packet object for every recipient, so it serialises once. */
    public static void send(EffectContext ctx, @Nullable Ref<EntityStore> subject, int audience, @Nullable Vector3d centre, double range,
                     com.hypixel.hytale.protocol.ToClientPacket packet)
    {
        each(ctx, subject, audience, centre, range, (player, distance) -> player.getPacketHandler().write(packet));
    }

    /** Each target when {@code subject < 0}, else the one subject. */
    static void forEach(EffectContext ctx, int subject, java.util.function.Consumer<Ref<EntityStore>> body)
    {
        if (subject >= 0)
        {
            Ref<EntityStore> r = ctx.subject(subject);
            if (r != null) body.accept(r);
            return;
        }
        for (int i = 0; i < ctx.targetCount(); i++) body.accept(ctx.targetAt(i));
    }

    /** {@code At}: a subject, or {@code Targets} (each selected target) as -1. */
    static int at(Linker l, @Nullable String at, int fallback)
    {
        if ("Targets".equals(at)) return -1;
        return subject(l, at, fallback);
    }

    // ======================== ScreenShake ========================
    /**
     * {@code { "ScreenShake": "Impact" }} or
     * {@code { "ScreenShake": { "Effect": "Impact", "Intensity": "0.4 + 0.3 * Charge", "Radius": 24, "Falloff": true, "Mode": "Sum", "Audience": "Self" } }}.
     * {@code Effect} is a CameraEffect asset (it owns the shake's shape); {@code Intensity} goes through
     * its curve; {@code Falloff} scales to zero at {@code Radius} (default 24). Only players have cameras.
     */
    public static final class ShakeSpec implements OpSpec
    {
        public static final BuilderCodec<ShakeSpec> CODEC = BuilderCodec.builder(ShakeSpec.class, ShakeSpec::new)
            .append(new KeyedCodec<>("Effect", Codec.STRING), (s, v) -> s.effect = v, s -> s.effect).add()
            .append(new KeyedCodec<>("Intensity", Formula.CODEC), (s, v) -> s.intensity = v, s -> s.intensity).add()
            .append(new KeyedCodec<>("Radius", Formula.CODEC), (s, v) -> s.radius = v, s -> s.radius).add()
            .append(new KeyedCodec<>("Falloff", Codec.BOOLEAN), (s, v) -> s.falloff = v, s -> s.falloff).add()
            .append(new KeyedCodec<>("Mode", Codec.STRING), (s, v) -> s.mode = v, s -> s.mode).add()
            .append(new KeyedCodec<>("Audience", Codec.STRING), (s, v) -> s.audience = v, s -> s.audience).add()
            .append(new KeyedCodec<>("At", Codec.STRING), (s, v) -> s.at = v, s -> s.at).add()
            .build();

        String effect, mode, audience, at;
        Formula intensity, radius;
        boolean falloff;

        @Override
        public Op link(Linker l)
        {
            String id = l.text(effect);
            int index = id != null && CameraEffect.getAssetMap() != null ? CameraEffect.getAssetMap().getIndex(id) : Integer.MIN_VALUE;
            if (index < 0 || index == Integer.MIN_VALUE)
            {
                l.error("'" + id + "' is not a camera effect");
                return ctx -> true;
            }
            AccumulationMode m = null;
            if (mode != null)
            {
                try
                {
                    m = AccumulationMode.valueOf(mode);
                }
                catch (IllegalArgumentException e)
                {
                    l.error("Mode is Set, Sum or Average");
                }
            }
            return new ShakeOp(index, l.optionalExpr(intensity), l.expr(radius, Expr.of(24f)), falloff, m, audience(l, audience),
                subject(l, at, Symbol.S_SELF));
        }
    }

    record ShakeOp(int effect, @Nullable Expr intensity, Expr radius, boolean falloff, @Nullable AccumulationMode mode, int audience,
                   int subject) implements Op
    {
        @Override
        public boolean run(EffectContext ctx)
        {
            CameraEffect asset = CameraEffect.getAssetMap().getAsset(effect);
            if (asset == null) return true;
            Ref<EntityStore> who = ctx.subject(subject);
            Vector3d centre = new Vector3d();
            boolean placed = ctx.position(who, centre);
            if (!placed && audience != SELF) return true;
            CameraShakeEffect packet = intensity != null ? asset.createCameraShakePacket(intensity.eval(ctx)) : asset.createCameraShakePacket();
            if (mode != null) packet.mode = mode;
            double reach = Math.max(0.0, radius.eval(ctx));
            if (!falloff)
            {
                send(ctx, who, audience, placed ? centre : null, reach, packet);
                return true;
            }
            float full = packet.intensity;
            each(ctx, who, audience, placed ? centre : null, reach, (player, distance) ->
            {
                float scaled = reach > 0 ? full * (float) Math.max(0.0, 1.0 - distance / reach) : full;
                if (scaled <= 0f) return;
                CameraShakeEffect felt = new CameraShakeEffect(packet);
                felt.intensity = scaled;
                player.getPacketHandler().writeNoCache(felt);
            });
            return true;
        }
    }

    // ======================== AttachParticle / Trail ========================
    /** {@code "Offset": { "X": 0, "Y": 0.8, "Z": 0 }}. */
    public static final class OffsetSpec
    {
        public static final BuilderCodec<OffsetSpec> CODEC = BuilderCodec.builder(OffsetSpec.class, OffsetSpec::new)
            .append(new KeyedCodec<>("X", Formula.CODEC), (s, v) -> s.x = v, s -> s.x).add()
            .append(new KeyedCodec<>("Y", Formula.CODEC), (s, v) -> s.y = v, s -> s.y).add()
            .append(new KeyedCodec<>("Z", Formula.CODEC), (s, v) -> s.z = v, s -> s.z).add()
            .build();

        Formula x, y, z;
    }

    /**
     * Mounts a particle system on an entity's model so it rides the animation.
     *
     * <pre>
     * { "AttachParticle": "Aaf_Blue_Control" }
     * { "AttachParticle": { "Id": "Vfx_Hand_Glow", "Bone": "R-Hand", "At": "Owner" } }
     * { "AttachParticle": { "Id": "Vfx_Burn", "At": "Targets", "Detached": true, "Offset": { "Y": 0.8 } } }
     * { "Trail": { "Id": "Vfx_Sword_Trail", "Bone": "Handle", "Colour": "#33CCFF", "Audience": "Others" } }
     * </pre>
     * {@code Part}: Self (default), PrimaryItem (Trail's default) or SecondaryItem; {@code Bone} a node on
     * it. {@code Detached} freezes it at the spawn pose. {@code ClearOnRemove} makes its particles vanish
     * with the entity; stop a live one with {@code StopParticle}. Yaw/Pitch/Roll in degrees.
     */
    public static final class AttachSpec implements OpSpec
    {
        public static final BuilderCodec<AttachSpec> CODEC = codec(AttachSpec::new);
        public static final BuilderCodec<AttachSpec> TRAIL_CODEC = codec(AttachSpec::trail);

        private static BuilderCodec<AttachSpec> codec(java.util.function.Supplier<AttachSpec> make)
        {
            return BuilderCodec.builder(AttachSpec.class, make)
                .append(new KeyedCodec<>("Id", Codec.STRING), (s, v) -> s.id = v, s -> s.id).add()
                .append(new KeyedCodec<>("Part", Codec.STRING), (s, v) -> s.part = v, s -> s.part).add()
                .append(new KeyedCodec<>("Bone", Codec.STRING), (s, v) -> s.bone = v, s -> s.bone).add()
                .append(new KeyedCodec<>("Scale", Formula.CODEC), (s, v) -> s.scale = v, s -> s.scale).add()
                .append(new KeyedCodec<>("Colour", Codec.STRING), (s, v) -> s.colour = v, s -> s.colour).add()
                .append(new KeyedCodec<>("Offset", OffsetSpec.CODEC), (s, v) -> s.offset = v, s -> s.offset).add()
                .append(new KeyedCodec<>("Yaw", Formula.CODEC), (s, v) -> s.yaw = v, s -> s.yaw).add()
                .append(new KeyedCodec<>("Pitch", Formula.CODEC), (s, v) -> s.pitch = v, s -> s.pitch).add()
                .append(new KeyedCodec<>("Roll", Formula.CODEC), (s, v) -> s.roll = v, s -> s.roll).add()
                .append(new KeyedCodec<>("Detached", Codec.BOOLEAN), (s, v) -> s.detached = v, s -> s.detached).add()
                .append(new KeyedCodec<>("ClearOnRemove", Codec.BOOLEAN), (s, v) -> s.clearOnRemove = v, s -> s.clearOnRemove).add()
                .append(new KeyedCodec<>("Audience", Codec.STRING), (s, v) -> s.audience = v, s -> s.audience).add()
                .append(new KeyedCodec<>("At", Codec.STRING), (s, v) -> s.at = v, s -> s.at).add()
                .append(new KeyedCodec<>("Range", Formula.CODEC), (s, v) -> s.range = v, s -> s.range).add()
                .build();
        }

        static AttachSpec trail()
        {
            AttachSpec s = new AttachSpec();
            s.defaultPart = EntityPart.PrimaryItem;
            return s;
        }

        String id, part, bone, colour, audience, at;
        Formula scale, yaw, pitch, roll, range;
        OffsetSpec offset;
        boolean detached, clearOnRemove;
        EntityPart defaultPart = EntityPart.Self;

        @Override
        public Op link(Linker l)
        {
            String name = particle(l, id);
            EntityPart p = defaultPart;
            if (part != null)
            {
                try
                {
                    p = EntityPart.valueOf(part);
                }
                catch (IllegalArgumentException e)
                {
                    l.error("Part is Self, PrimaryItem or SecondaryItem");
                }
            }
            return new AttachOp(name, p, l.text(bone), l.expr(scale, Expr.ONE), colour(l, colour),
                offset != null ? l.expr(offset.x, Expr.ZERO) : Expr.ZERO, offset != null ? l.expr(offset.y, Expr.ZERO) : Expr.ZERO,
                offset != null ? l.expr(offset.z, Expr.ZERO) : Expr.ZERO, l.expr(yaw, Expr.ZERO), l.expr(pitch, Expr.ZERO),
                l.expr(roll, Expr.ZERO), detached, clearOnRemove, audience(l, audience), at(l, at, Symbol.S_SELF), l.expr(range, Expr.ZERO));
        }
    }

    record AttachOp(String id, EntityPart part, @Nullable String bone, Expr scale, @Nullable Color colour, Expr ox, Expr oy, Expr oz,
                    Expr yaw, Expr pitch, Expr roll, boolean detached, boolean clearOnRemove, int audience, int subject, Expr range) implements Op
    {
        @Override
        public boolean run(EffectContext ctx)
        {
            forEach(ctx, subject, who ->
            {
                if (!who.isValid()) return;
                NetworkId net = ctx.access.getComponent(who, NetworkId.getComponentType());
                if (net == null) return;
                Vector3d where = new Vector3d();
                if (!ctx.position(who, where) && audience != SELF) return;
                ctx.target = who;
                float x = ox.eval(ctx), y = oy.eval(ctx), z = oz.eval(ctx);
                float ry = yaw.eval(ctx), rp = pitch.eval(ctx), rr = roll.eval(ctx);
                // Degrees: the engine copies model-particle rotation from asset to packet unconverted.
                ModelParticle particle = new ModelParticle(id, scale.eval(ctx), colour, part, bone,
                    x == 0f && y == 0f && z == 0f ? null : new Vector3f(x, y, z),
                    ry == 0f && rp == 0f && rr == 0f ? null : new Direction(ry, rp, rr), detached, clearOnRemove);
                send(ctx, who, audience, where, range.eval(ctx), new SpawnModelParticles(net.getId(), new ModelParticle[] { particle }));
            });
            ctx.target = null;
            return true;
        }
    }

    // ======================== StopParticle ========================
    /**
     * {@code { "StopParticle": "Aaf_Blue_Control" }} or
     * {@code { "StopParticle": { "Ids": ["A", "B"], "Radius": 3, "Instant": true, "At": "Owner" } }}: cancels
     * live particle systems in a box around the anchor (every system when no id is given). {@code Instant}
     * removes the particles already flying.
     */
    public static final class StopSpec implements OpSpec
    {
        public static final BuilderCodec<StopSpec> CODEC = BuilderCodec.builder(StopSpec.class, StopSpec::new)
            .append(new KeyedCodec<>("Id", Codec.STRING), (s, v) -> s.id = v, s -> s.id).add()
            .append(new KeyedCodec<>("Ids", Codec.STRING_ARRAY), (s, v) -> s.ids = v, s -> s.ids).add()
            .append(new KeyedCodec<>("Radius", Formula.CODEC), (s, v) -> s.radius = v, s -> s.radius).add()
            .append(new KeyedCodec<>("Instant", Codec.BOOLEAN), (s, v) -> s.instant = v, s -> s.instant).add()
            .append(new KeyedCodec<>("Audience", Codec.STRING), (s, v) -> s.audience = v, s -> s.audience).add()
            .append(new KeyedCodec<>("At", Codec.STRING), (s, v) -> s.at = v, s -> s.at).add()
            .build();

        String id, audience, at;
        String[] ids;
        Formula radius;
        boolean instant;

        @Override
        public Op link(Linker l)
        {
            String[] names = ids != null ? ids : id != null ? new String[] { id } : null;
            if (names != null)
            {
                names = names.clone();
                for (int i = 0; i < names.length; i++) names[i] = particle(l, names[i]);
            }
            String[] stop = names;
            Expr r = l.expr(radius, Expr.of(8f));
            int aud = audience(l, audience), subject = subject(l, at, Symbol.S_SELF);
            boolean now = instant;
            return ctx ->
            {
                Ref<EntityStore> who = ctx.subject(subject);
                Vector3d c = POS.get();
                if (!ctx.position(who, c)) return true;
                double reach = Math.max(0, r.eval(ctx));
                CancelParticleSystems packet = new CancelParticleSystems(new Position(c.x - reach, c.y - reach, c.z - reach),
                    new Position(c.x + reach, c.y + reach, c.z + reach), stop, now);
                send(ctx, who, aud, new Vector3d(c), reach + ParticleUtil.DEFAULT_PARTICLE_DISTANCE, packet);
                return true;
            };
        }
    }

    // ======================== Outline ========================
    /**
     * {@code { "Outline": { "Radius": "Radius", "Colour": "#7a3cff", "Seconds": 1.2 } }}; bare = Radius. A volume
     * the client draws as a wireframe (a domain's sphere, a barrier's box): one packet for the whole shape
     * where particles would need hundreds, sent only to the players within {@code Range}. It fades after
     * {@code Seconds}, so an {@code Every} a little shorter keeps it up for as long as the entity lives.
     * {@code Shape} is Sphere, Cube or Cylinder; {@code Height} (default the diameter) stretches the last two.
     * {@code Solid: true} fills it at {@code Opacity}.
     */
    public static final class OutlineSpec implements OpSpec
    {
        public static final BuilderCodec<OutlineSpec> CODEC = BuilderCodec.builder(OutlineSpec.class, OutlineSpec::new)
            .append(new KeyedCodec<>("Radius", Formula.CODEC), (s, v) -> s.radius = v, s -> s.radius).add()
            .append(new KeyedCodec<>("Shape", Codec.STRING), (s, v) -> s.shape = v, s -> s.shape).add()
            .append(new KeyedCodec<>("Height", Formula.CODEC), (s, v) -> s.height = v, s -> s.height).add()
            .append(new KeyedCodec<>("Colour", Codec.STRING), (s, v) -> s.colour = v, s -> s.colour).add()
            .append(new KeyedCodec<>("Opacity", Formula.CODEC), (s, v) -> s.opacity = v, s -> s.opacity).add()
            .append(new KeyedCodec<>("Seconds", Formula.CODEC), (s, v) -> s.seconds = v, s -> s.seconds).add()
            .append(new KeyedCodec<>("Range", Formula.CODEC), (s, v) -> s.range = v, s -> s.range).add()
            .append(new KeyedCodec<>("Solid", Codec.BOOLEAN), (s, v) -> s.solid = v, s -> s.solid).add()
            .append(new KeyedCodec<>("At", Codec.STRING), (s, v) -> s.at = v, s -> s.at).add()
            .build();

        Formula radius, height, opacity, seconds, range;
        String shape, colour, at;
        boolean solid;

        @Override
        public Op link(Linker l)
        {
            DebugShape kind = switch (shape == null ? "Sphere" : shape)
            {
                case "Sphere" -> DebugShape.Sphere;
                case "Cube" -> DebugShape.Cube;
                case "Cylinder" -> DebugShape.Cylinder;
                default ->
                {
                    l.error("Shape is Sphere, Cube or Cylinder");
                    yield DebugShape.Sphere;
                }
            };
            Color c = colour(l, colour);
            Vector3f rgb = c == null ? new Vector3f(1f, 1f, 1f) : new Vector3f((c.red & 0xFF) / 255f, (c.green & 0xFF) / 255f, (c.blue & 0xFF) / 255f);
            byte flags = (byte) (solid ? 0 : DebugUtils.FLAG_NO_SOLID);
            return new OutlineOp(kind, l.expr(radius, Expr.ONE), l.optionalExpr(height), rgb, l.expr(opacity, Expr.of(0.35f)),
                l.expr(seconds, Expr.ONE), l.expr(range, Expr.of(64f)), flags, subject(l, at, Symbol.S_SELF));
        }
    }

    record OutlineOp(DebugShape kind, Expr radius, @Nullable Expr height, Vector3f rgb, Expr opacity, Expr seconds, Expr range, byte flags,
                     int subject) implements Op
    {
        @Override
        public boolean run(EffectContext ctx)
        {
            Ref<EntityStore> who = ctx.subject(subject);
            Vector3d at = POS.get();
            float r = radius.eval(ctx);
            if (r <= 0f || !ctx.position(who, at)) return true;
            // Debug shapes are sized whole, not by half-extent.
            double across = r * 2.0, tall = height != null ? Math.max(0f, height.eval(ctx)) : across;
            Matrix4d m = new Matrix4d().translate(at.x, at.y, at.z).scale(across, tall, across);
            DisplayDebug packet = new DisplayDebug(kind, Matrix4dUtil.asFloatData(m), rgb, Math.max(0.05f, seconds.eval(ctx)), flags, null,
                Math.max(0f, Math.min(1f, opacity.eval(ctx))), null);
            send(ctx, who, ALL, at, Math.max(1f, range.eval(ctx)), packet);
            return true;
        }
    }

    // ======================== ShowShape ========================
    /**
     * Authoring aid: draws a {@link BlockShape} as particles at sampled block centres, so a carve can be
     * seen before it is turned on. {@code { "ShowShape": { "Shape": { "Blade": { "Length": 3 } }, "Particle": "Magic_Hit", "Every": 4 } }}.
     * {@code Limit} (default 96) caps the packets per run.
     */
    public static final class ShowShapeSpec implements OpSpec
    {
        public static final BuilderCodec<ShowShapeSpec> CODEC = BuilderCodec.builder(ShowShapeSpec.class, ShowShapeSpec::new)
            .append(new KeyedCodec<>("Shape", BlockShape.Spec.CODEC), (s, v) -> s.shape = v, s -> s.shape).add()
            .append(new KeyedCodec<>("Particle", Codec.STRING), (s, v) -> s.particle = v, s -> s.particle).add()
            .append(new KeyedCodec<>("Every", Codec.INTEGER), (s, v) -> s.every = v, s -> s.every).add()
            .append(new KeyedCodec<>("Limit", Codec.INTEGER), (s, v) -> s.limit = v, s -> s.limit).add()
            .append(new KeyedCodec<>("Scale", Formula.CODEC), (s, v) -> s.scale = v, s -> s.scale).add()
            .append(new KeyedCodec<>("Colour", Codec.STRING), (s, v) -> s.colour = v, s -> s.colour).add()
            .append(new KeyedCodec<>("Seconds", Formula.CODEC), (s, v) -> s.seconds = v, s -> s.seconds).add()
            .build();

        BlockShape.Spec shape;
        String particle, colour;
        int every = 4, limit = 96;
        Formula scale, seconds;

        @Override
        public Op link(Linker l)
        {
            if (shape == null)
            {
                l.error("ShowShape needs a Shape");
                return ctx -> true;
            }
            BlockShape s = shape.link(l);
            if (s == null) return ctx -> true;
            String id = particle(l, particle != null ? particle : "Magic_Hit");
            Color tint = colour(l, colour);
            Expr sc = l.expr(scale, Expr.of(0.25f)), secs = l.expr(seconds, Expr.ZERO);
            int step = Math.max(1, every), cap = Math.max(1, limit);
            return ctx ->
            {
                BlockShape.Placed p = new BlockShape.Placed();
                if (!s.place(ctx, p)) return true;
                float size = sc.eval(ctx), life = Math.max(0f, secs.eval(ctx));
                int[] seen = { 0, 0 };
                Vector3d centre = new Vector3d(p.cx, p.cy, p.cz);
                p.forEach((x, y, z) ->
                {
                    if (seen[1] >= cap || seen[0]++ % step != 0) return;
                    seen[1]++;
                    send(ctx, null, ALL, centre, 0, new SpawnParticleSystem(id, null, new Position(x + 0.5, y + 0.5, z + 0.5), null, size, tint, life));
                });
                return true;
            };
        }
    }
}
