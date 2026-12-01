package me.antir.abilityframework.builtin.ability7.op;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.protocol.Color;
import com.hypixel.hytale.protocol.Position;
import com.hypixel.hytale.protocol.SoundCategory;
import com.hypixel.hytale.protocol.packets.world.PlaySoundEvent3D;
import com.hypixel.hytale.protocol.packets.world.SpawnParticleSystem;
import com.hypixel.hytale.server.core.asset.type.soundevent.config.SoundEvent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.SoundUtil;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.bundle.RawBsonArrayCodec;
import org.bson.BsonValue;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.Formula;
import me.antir.abilityframework.builtin.ability7.expr.Symbol;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import me.antir.abilityframework.builtin.ability7.runtime.Op;
import me.antir.abilityframework.builtin.ability7.runtime.Presentation;
import org.joml.Vector3d;

/**
 * Presentation. Sent straight away: it changes nothing a later read could see, so it does not need
 * the sinks' ordering.
 */
public final class FxOps
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();
    private static final ThreadLocal<Vector3d> POS = ThreadLocal.withInitial(Vector3d::new);

    private FxOps() {}

    private static int subject(String at)
    {
        if (at == null) return Symbol.S_SELF;
        return switch (at)
        {
            case "Owner", "Caster" -> Symbol.S_OWNER;
            case "Targets" -> -1;
            default -> Symbol.S_SELF;
        };
    }

    /** Each target when {@code subject < 0}, else the one subject. */
    private static void each(EffectContext ctx, int subject, java.util.function.Consumer<Ref<EntityStore>> body)
    {
        if (subject >= 0)
        {
            body.accept(ctx.subject(subject));
            return;
        }
        for (int i = 0; i < ctx.targetCount(); i++) body.accept(ctx.targetAt(i));
    }

    /**
     * {@code { "Sound": "SFX_Blue_Stage" }} or
     * {@code { "Sound": { "Id": "...", "At": "Targets", "Volume": 1, "Pitch": 1, "Audience": "Others", "Range": 60 } }}.
     * {@code At} is an anchor (see {@link Anchor}: a subject, {@code Block}, a {@code Look}, an {@code Offset}).
     * {@code Audience}: {@code All} (a world sound, the default), {@code Self} (only the subject's player
     * hears it, in the world), {@code Others} (everyone near but the subject), {@code Local} (the subject's
     * player hears it in their head, gen-4's {@code Mode: Local}). {@code Viewer} names whose player
     * {@code Self}/{@code Local} means when it is not the anchor's subject. {@code Range} widens who
     * hears a world sound past the asset's own distance.
     */
    public static final class SoundSpec implements OpSpec
    {
        public static final BuilderCodec<SoundSpec> CODEC = BuilderCodec.builder(SoundSpec.class, SoundSpec::new)
            .append(new KeyedCodec<>("Id", Codec.STRING), (s, v) -> s.id = v, s -> s.id).add()
            .append(new KeyedCodec<>("At", RawBsonArrayCodec.INSTANCE), (s, v) -> s.at = v, s -> s.at).add()
            .append(new KeyedCodec<>("Volume", Codec.FLOAT), (s, v) -> s.volume = v, s -> s.volume).add()
            .append(new KeyedCodec<>("Pitch", Codec.FLOAT), (s, v) -> s.pitch = v, s -> s.pitch).add()
            .append(new KeyedCodec<>("Audience", Codec.STRING), (s, v) -> s.audience = v, s -> s.audience).add()
            .append(new KeyedCodec<>("Viewer", Codec.STRING), (s, v) -> s.viewer = v, s -> s.viewer).add()
            .append(new KeyedCodec<>("Range", Formula.CODEC), (s, v) -> s.range = v, s -> s.range).add()
            .build();

        String id, audience, viewer;
        BsonValue at;
        float volume = 1f, pitch = 1f;
        Formula range;

        @Override
        public Op link(Linker l)
        {
            // "" = no sound: a bundle whose caller already sounds the move (a Chain swing plays its own).
            if (id != null && l.text(id).isEmpty()) return ctx -> true;
            int index = l.soundIndex(id);
            Anchor anchor = Anchor.parse(l, at, Anchor.SELF);
            boolean local = "Local".equals(audience);
            int aud = local ? VfxOps.SELF : VfxOps.audience(l, audience);
            int who = viewer != null ? Anchor.parse(l, new org.bson.BsonString(viewer), Anchor.SELF).subject() : -2;
            Expr reach = l.optionalExpr(range);
            float vol = volume, pit = pitch;
            return ctx ->
            {
                if (index < 0) return true;
                each(ctx, anchor, () ->
                {
                    Vector3d p = POS.get();
                    if (!anchor.resolve(ctx, p)) return;
                    Ref<EntityStore> subject = who >= 0 ? ctx.subject(who) : anchor.entity(ctx);
                    if (local)
                    {
                        PlayerRef player = subject != null && subject.isValid() ? ctx.access.getComponent(subject, PlayerRef.getComponentType()) : null;
                        if (player != null) SoundUtil.playSoundEvent2dToPlayer(player, index, SoundCategory.SFX, vol, pit);
                        return;
                    }
                    if (aud == VfxOps.ALL && reach == null)
                    {
                        SoundUtil.playSoundEvent3d(index, SoundCategory.SFX, p.x, p.y, p.z, vol, pit, ctx.access);
                        return;
                    }
                    PlaySoundEvent3D packet = new PlaySoundEvent3D(index, SoundCategory.SFX, null, new Position(p.x, p.y, p.z), vol, pit);
                    double r = reach != null ? reach.eval(ctx) : maxDistance(index);
                    VfxOps.send(ctx, subject, aud, new Vector3d(p), r, packet);
                });
                return true;
            };
        }

        private static double maxDistance(int index)
        {
            SoundEvent e = SoundEvent.getAssetMap().getAsset(index);
            return e != null ? e.getMaxDistance() : 32.0;
        }
    }

    /** Once per target for a {@code Targets} anchor (the target current), else once. */
    private static void each(EffectContext ctx, Anchor anchor, Runnable body)
    {
        if (!anchor.perTarget())
        {
            body.run();
            return;
        }
        Ref<EntityStore> saved = ctx.target;
        for (int i = 0; i < ctx.targetCount(); i++)
        {
            ctx.target = ctx.targetAt(i);
            body.run();
        }
        ctx.target = saved;
    }

    /**
     * {@code { "Particle": "Blue_Burst" }} or
     * {@code { "Particle": { "Id": "...", "At": "Targets", "Up": 1, "Scale": "2.4 * Charge", "Colour": "#66CCFF", "Seconds": 0.5, "Audience": "Self" } }}.
     * {@code Seconds} caps how long the system runs (0 = its own length); {@code Audience} as on the
     * other presentation ops.
     */
    public static final class ParticleSpec implements OpSpec
    {
        public static final BuilderCodec<ParticleSpec> CODEC = BuilderCodec.builder(ParticleSpec.class, ParticleSpec::new)
            .append(new KeyedCodec<>("Id", Codec.STRING), (s, v) -> s.id = v, s -> s.id).add()
            .append(new KeyedCodec<>("At", RawBsonArrayCodec.INSTANCE), (s, v) -> s.at = v, s -> s.at).add()
            .append(new KeyedCodec<>("Up", Formula.CODEC), (s, v) -> s.up = v, s -> s.up).add()
            .append(new KeyedCodec<>("Forward", Formula.CODEC), (s, v) -> s.forward = v, s -> s.forward).add()
            .append(new KeyedCodec<>("Right", Formula.CODEC), (s, v) -> s.right = v, s -> s.right).add()
            .append(new KeyedCodec<>("Flat", Codec.BOOLEAN), (s, v) -> s.flat = v, s -> s.flat).add()
            .append(new KeyedCodec<>("Scale", Formula.CODEC), (s, v) -> s.scale = v, s -> s.scale).add()
            .append(new KeyedCodec<>("Colour", Codec.STRING), (s, v) -> s.colour = v, s -> s.colour).add()
            .append(new KeyedCodec<>("Seconds", Formula.CODEC), (s, v) -> s.seconds = v, s -> s.seconds).add()
            .append(new KeyedCodec<>("Audience", Codec.STRING), (s, v) -> s.audience = v, s -> s.audience).add()
            .append(new KeyedCodec<>("Viewer", Codec.STRING), (s, v) -> s.viewer = v, s -> s.viewer).add()
            .append(new KeyedCodec<>("Aimed", Codec.BOOLEAN), (s, v) -> s.aimed = v, s -> s.aimed).add()
            .build();

        String id, colour, audience, viewer;
        BsonValue at;
        Formula up, forward, right, scale, seconds;
        boolean flat, aimed;

        @Override
        public Op link(Linker l)
        {
            String name = VfxOps.particle(l, id);
            // Forward/Right go along the caster's look (Flat levels it); Up is added after, straight up.
            Anchor anchor = Anchor.parse(l, at, Anchor.SELF).withOffset(l.optionalExpr(forward), null, l.optionalExpr(right), flat);
            Expr lift = l.expr(up, Expr.ZERO), size = l.expr(scale, Expr.ONE), life = l.expr(seconds, Expr.ZERO);
            Color tint = VfxOps.colour(l, colour);
            int aud = VfxOps.audience(l, audience);
            // Viewer: whose player Self (and Others' exclusion) means, when not the anchor's subject (a halo
            // drawn on a marked body that only its marker sees).
            int who = viewer != null ? Anchor.parse(l, new org.bson.BsonString(viewer), Anchor.SELF).subject() : -2;
            // Aimed: the system is turned to the caster's look, so one authored along its own Z (a beam column) points down the crosshair.
            boolean look = aimed;
            return ctx ->
            {
                each(ctx, anchor, () ->
                {
                    Vector3d p = POS.get();
                    if (!anchor.resolve(ctx, p)) return;
                    p.y += lift.eval(ctx);
                    SpawnParticleSystem packet = new SpawnParticleSystem(name, null, new Position(p.x, p.y, p.z), look ? aim(ctx) : null, size.eval(ctx), tint,
                        Math.max(0f, life.eval(ctx)));
                    VfxOps.send(ctx, who >= 0 ? ctx.subject(who) : anchor.entity(ctx), aud, new Vector3d(p), 0, packet);
                });
                return true;
            };
        }
    }

    /** The caster's look as a particle rotation (radians), or null when it has no head to read. */
    @javax.annotation.Nullable
    static com.hypixel.hytale.protocol.Direction aim(EffectContext ctx)
    {
        if (ctx.caster == null || !ctx.caster.isValid()) return null;
        var head = ctx.access.getComponent(ctx.caster, com.hypixel.hytale.server.core.modules.entity.component.HeadRotation.getComponentType());
        if (head == null) return null;
        var look = head.getRotation();
        return new com.hypixel.hytale.protocol.Direction(look.yaw(), look.pitch(), look.roll());
    }

    /** {@code { "Chat": "Reverse Technique: on" }} or {@code { "Chat": { "Text": "server...", "At": "Targets" } }}: a chat line. */
    public static final class ChatSpec implements OpSpec
    {
        public static final BuilderCodec<ChatSpec> CODEC = BuilderCodec.builder(ChatSpec.class, ChatSpec::new)
            .append(new KeyedCodec<>("Text", Codec.STRING), (s, v) -> s.text = v, s -> s.text).add()
            .append(new KeyedCodec<>("At", Codec.STRING), (s, v) -> s.at = v, s -> s.at).add()
            .build();

        String text, at;

        @Override
        public Op link(Linker l)
        {
            String t = l.text(text);
            if (t == null) l.error("Chat needs Text");
            int subject = subject(at);
            return ctx ->
            {
                if (t != null) each(ctx, subject, ref -> Presentation.chat(ctx.access, ref, t));
                return true;
            };
        }
    }

    /**
     * {@code { "Notify": "Maximum armed" }} or {@code { "Notify": { "Text": "server.ability7.notify.x", "Detail": "...", "At": "Owner" } }}:
     * a notification on the player's screen. A text starting with {@code server.} is a translation key.
     */
    public static final class NotifySpec implements OpSpec
    {
        public static final BuilderCodec<NotifySpec> CODEC = BuilderCodec.builder(NotifySpec.class, NotifySpec::new)
            .append(new KeyedCodec<>("Text", Codec.STRING), (s, v) -> s.text = v, s -> s.text).add()
            .append(new KeyedCodec<>("Detail", Codec.STRING), (s, v) -> s.detail = v, s -> s.detail).add()
            .append(new KeyedCodec<>("At", Codec.STRING), (s, v) -> s.at = v, s -> s.at).add()
            .append(new KeyedCodec<>("Style", Codec.STRING), (s, v) -> s.style = v, s -> s.style).add()
            .build();

        String text, detail, at, style;

        @Override
        public Op link(Linker l)
        {
            String t = l.text(text), d = l.text(detail);
            if (t == null) l.error("Notify needs Text");
            int subject = subject(at);
            com.hypixel.hytale.protocol.packets.interface_.NotificationStyle look = com.hypixel.hytale.protocol.packets.interface_.NotificationStyle.Default;
            if (style != null)
            {
                try
                {
                    look = com.hypixel.hytale.protocol.packets.interface_.NotificationStyle.valueOf(l.text(style));
                }
                catch (IllegalArgumentException e)
                {
                    l.error("'" + style + "' is not a notification style");
                }
            }
            var shown = look;
            return ctx ->
            {
                if (t != null) each(ctx, subject, ref -> Presentation.notify(ctx.access, ref, t, d, shown));
                return true;
            };
        }
    }

    /** {@code { "Log": "Charge * 2" }}: logs a formula's value with the hook's context. For authoring. */
    public static final class LogSpec implements OpSpec
    {
        public static final BuilderCodec<LogSpec> CODEC = BuilderCodec.builder(LogSpec.class, LogSpec::new)
            .append(new KeyedCodec<>("Value", Formula.CODEC), (s, v) -> s.value = v, s -> s.value).add()
            .build();

        Formula value;

        @Override
        public Op link(Linker l)
        {
            Expr e = l.expr(value);
            return ctx ->
            {
                LOGGER.atInfo().log("[ability7] %s = %s (targets %d, tick %d)", e.source(), e.eval(ctx), ctx.targetCount(), ctx.now);
                return true;
            };
        }
    }
}
