package me.antir.abilityframework.builtin.ability7.op;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.math.shape.Box;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.modules.entity.component.BoundingBox;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.teleport.Teleport;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.bundle.RawBsonArrayCodec;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.Formula;
import me.antir.abilityframework.builtin.ability7.expr.Symbol;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import me.antir.abilityframework.builtin.ability7.runtime.Op;
import me.antir.abilityframework.components.PulledBy;
import me.antir.abilityframework.components.RepelField;
import me.antir.abilityframework.util.VelocityUtil;
import org.bson.BsonValue;
import org.joml.Vector3d;

import javax.annotation.Nullable;

/**
 * Bodies moved by claim rather than by impulse: the deadline pull, the keep-out field, the teleport.
 * Each op works out what it wants when it runs (positions, numbers) and writes the claim at the flush.
 */
public final class MotionOps
{
    private MotionOps() {}

    private static int subject(Linker l, @Nullable String name, int fallback) {
        return name == null ? fallback : Anchor.parse(l, new org.bson.BsonString(name), Anchor.SELF).subject();
    }

    // ======================== Pull ========================
    /**
     * Drags each target to an entity on a deadline: the {@code PulledBy} lease {@code PullSystems.Drag}
     * drives every tick. Speed is re-solved each tick as the gap left over the time left, so every body
     * arrives on the same beat whatever its range.
     *
     * <pre>
     * { "Pull": { "Toward": "Self", "Time": 0.35, "StopRange": 1.1, "MinSpeed": 8, "Speed": 28, "Arc": 0, "Stop": false } }
     * { "Pull": { "Time": "Grip", "Inner": "Bite", "InnerTime": "GripBite", "InnerMinSpeed": 12 } }
     * { "Pull": { "To": { "Look": { "Range": 14 }, "Offset": { "Up": -1.6 } }, "Time": 0.2, "Arc": 0, "StopRange": 0.3 } }
     * </pre>
     *
     * <ul>
     * <li>{@code Toward}: the anchor, re-read every tick (Self = the orb in an entity's hooks; Owner, Caster, Target).</li>
     * <li>{@code To}: a placement instead (Look, Point, Block, an entity's spot), resolved ONCE when the op runs:
     *     the body is dragged to that fixed spot and, with {@code Stop}, stopped dead on it. A velocity blink.</li>
     * <li>{@code Time} (0.4), {@code Delay} (hooked before the drag), {@code Arc} (1.5: bow height; 0 straight),
     *     {@code StopRange} (1.5, to the body's edge), {@code Up} (aim above the anchor's feet), {@code MaxWidth}
     *     (wider bodies are exempt), {@code MinSpeed}/{@code Speed} (floor and cap), {@code Stop} (true: zero
     *     the body on release), {@code Constructs} (false: owned entities are left alone), {@code Ease} (0: seconds
     *     to wind up from rest to {@code Speed}, so a short clock drags rather than snaps).</li>
     * <li>{@code Inner} + {@code InnerTime}/{@code InnerSpeed}/{@code InnerMinSpeed}: inside that radius (to
     *     the anchor's origin, the circle a sweep of that radius draws) the drag solves against the harder
     *     clock. Crossing in tightens the deadline; crossing out never loosens it.</li>
     * <li>A rearm toward the same anchor while the drag runs keeps its clock (restarting it would flatten
     *     the speed profile every pulse and the body would never arrive). One pull per body; the newest wins.</li>
     * </ul>
     */
    public static final class PullSpec implements OpSpec
    {
        public static final BuilderCodec<PullSpec> CODEC = BuilderCodec.builder(PullSpec.class, PullSpec::new)
            .append(new KeyedCodec<>("Toward", Codec.STRING), (s, v) -> s.toward = v, s -> s.toward).add()
            .append(new KeyedCodec<>("To", RawBsonArrayCodec.INSTANCE), (s, v) -> s.to = v, s -> s.to).add()
            .append(new KeyedCodec<>("Time", Formula.CODEC), (s, v) -> s.time = v, s -> s.time).add()
            .append(new KeyedCodec<>("Delay", Formula.CODEC), (s, v) -> s.delay = v, s -> s.delay).add()
            .append(new KeyedCodec<>("Arc", Formula.CODEC), (s, v) -> s.arc = v, s -> s.arc).add()
            .append(new KeyedCodec<>("StopRange", Formula.CODEC), (s, v) -> s.stopRange = v, s -> s.stopRange).add()
            .append(new KeyedCodec<>("Up", Formula.CODEC), (s, v) -> s.up = v, s -> s.up).add()
            .append(new KeyedCodec<>("MaxWidth", Formula.CODEC), (s, v) -> s.maxWidth = v, s -> s.maxWidth).add()
            .append(new KeyedCodec<>("MinSpeed", Formula.CODEC), (s, v) -> s.minSpeed = v, s -> s.minSpeed).add()
            .append(new KeyedCodec<>("Speed", Formula.CODEC), (s, v) -> s.speed = v, s -> s.speed).add()
            .append(new KeyedCodec<>("Inner", Formula.CODEC), (s, v) -> s.inner = v, s -> s.inner).add()
            .append(new KeyedCodec<>("InnerTime", Formula.CODEC), (s, v) -> s.innerTime = v, s -> s.innerTime).add()
            .append(new KeyedCodec<>("InnerSpeed", Formula.CODEC), (s, v) -> s.innerSpeed = v, s -> s.innerSpeed).add()
            .append(new KeyedCodec<>("InnerMinSpeed", Formula.CODEC), (s, v) -> s.innerMinSpeed = v, s -> s.innerMinSpeed).add()
            .append(new KeyedCodec<>("Ease", Formula.CODEC), (s, v) -> s.ease = v, s -> s.ease).add()
            .append(new KeyedCodec<>("Stop", Codec.BOOLEAN), (s, v) -> s.stop = v, s -> s.stop).add()
            .append(new KeyedCodec<>("Constructs", Codec.BOOLEAN), (s, v) -> s.constructs = v, s -> s.constructs).add()
            .build();

        String toward;
        BsonValue to;
        Formula time, delay, arc, stopRange, up, maxWidth, minSpeed, speed, inner, innerTime, innerSpeed, innerMinSpeed, ease;
        boolean stop = true, constructs;

        @Override
        public Op link(Linker l)
        {
            if (inner != null && innerTime == null && innerSpeed == null && innerMinSpeed == null)
                l.error("an Inner radius needs something to change inside it: InnerTime (the harder clock), InnerSpeed or InnerMinSpeed");
            if (inner == null && (innerTime != null || innerSpeed != null || innerMinSpeed != null))
                l.error("an Inner dial needs an Inner radius to apply inside");
            if (to != null && toward != null) l.error("Pull takes Toward (an entity, followed) or To (a spot, fixed), not both");
            int anchor = subject(l, toward, Symbol.S_SELF);
            Anchor spot = to != null ? Anchor.parse(l, to, Anchor.SELF) : null;
            Expr t = l.expr(time, Expr.of(0.4f)), d = l.expr(delay, Expr.ZERO), a = l.expr(arc, Expr.of(1.5f)), sr = l.expr(stopRange, Expr.of(1.5f));
            Expr u = l.expr(up, Expr.ZERO), mw = l.optionalExpr(maxWidth), lo = l.expr(minSpeed, Expr.ZERO), hi = l.expr(speed, Expr.ZERO);
            Expr in = l.optionalExpr(inner), it = l.optionalExpr(innerTime), is = l.expr(innerSpeed, Expr.ZERO), im = l.expr(innerMinSpeed, Expr.ZERO);
            Expr es = l.expr(ease, Expr.ZERO);
            boolean zero = stop, any = constructs;
            return (TargetOps.PerTarget) (ctx, victim) ->
            {
                Ref<EntityStore> to = spot != null ? null : ctx.subject(anchor);
                Vector3d point = null;
                if (spot != null)
                {
                    point = new Vector3d();
                    if (!spot.resolve(ctx, point)) return;
                }
                else if (to == null || !to.isValid() || to.getIndex() == victim.getIndex()) return;
                Vector3d fixed = point;
                if (!any && Ability7.isOwned(ctx.access, victim)) return;
                if (mw != null && tooWide(ctx, victim, mw.eval(ctx))) return;
                float seconds = Math.max(0.05f, t.eval(ctx));
                float hooked = Math.max(0f, d.eval(ctx));
                float bow = Math.max(0f, a.eval(ctx)), range = Math.max(0f, sr.eval(ctx));
                double lift = u.eval(ctx);
                float floor = Math.max(0f, lo.eval(ctx)), cap = Math.max(0f, hi.eval(ctx));
                float band = in != null ? Math.max(0f, in.eval(ctx)) : 0f;
                float bandTime = it != null ? Math.max(0.05f, Math.min(seconds, it.eval(ctx))) : seconds;
                float bandCap = Math.max(0f, is.eval(ctx)), bandFloor = Math.max(0f, im.eval(ctx));
                float windUp = Math.max(0f, es.eval(ctx));
                ctx.sinks().later(store ->
                {
                    if (!victim.isValid() || (to != null && !to.isValid())) return;
                    PulledBy pull = store.getComponent(victim, PulledBy.getComponentType());
                    if (pull == null)
                    {
                        pull = new PulledBy();
                        store.addComponent(victim, PulledBy.getComponentType(), pull);
                    }
                    // A rearm refreshes the claim, not the clock; anything but a live drag toward this anchor starts fresh.
                    // A spot is always a fresh drag: two presses aim at two places.
                    boolean live = to != null && pull.anchor != null && pull.anchor.isValid() && pull.remaining > 0f && !pull.holding
                        && pull.anchor.getIndex() == to.getIndex();
                    pull.anchor = to;
                    pull.point = fixed;
                    pull.up = lift;
                    pull.arc = bow;
                    pull.stopRange = range;
                    pull.minSpeed = floor;
                    pull.maxSpeed = cap;
                    pull.stopOnRelease = zero;
                    pull.inner = band;
                    pull.innerTime = bandTime;
                    pull.innerMaxSpeed = bandCap;
                    pull.innerMinSpeed = bandFloor;
                    pull.ease = windUp;
                    if (!live)
                    {
                        pull.delay = hooked;
                        pull.time = seconds;
                        pull.remaining = seconds;
                        pull.timeout = hooked + seconds * (float) VelocityUtil.PULL_TIMEOUT;
                        pull.initialDistance = 0.0;
                        pull.ceiling = -1.0;
                    }
                });
            };
        }

        private static boolean tooWide(EffectContext ctx, Ref<EntityStore> victim, float limit)
        {
            if (limit <= 0f) return false;
            BoundingBox box = ctx.access.getComponent(victim, BoundingBox.getComponentType());
            if (box == null) return false;
            Box shape = box.getBoundingBox();
            return Math.max(shape.width(), shape.depth()) > limit;
        }
    }

    /** {@code { "EndPull": {} }}: each target's pull ends now, without zeroing it (whatever its Stop said). */
    public static final class EndPullSpec implements OpSpec
    {
        public static final BuilderCodec<EndPullSpec> CODEC = BuilderCodec.builder(EndPullSpec.class, EndPullSpec::new).build();

        @Override
        public Op link(Linker l)
        {
            return (TargetOps.PerTarget) (ctx, victim) -> ctx.sinks().later(store ->
            {
                if (victim.isValid()) store.tryRemoveComponent(victim, PulledBy.getComponentType());
            });
        }
    }

    // ======================== Repel ========================
    /**
     * A keep-out field on each target (usually Self): {@code Pull} in reverse. Bodies closing on the carrier
     * slow through a band from {@code Outer} and cannot cross the wall at {@code Radius}; anything inside the
     * wall is put back out. NPCs are held by position, players slowed through their movement speed. Lives
     * {@code For} seconds unless re-armed (re-arm it from a pulse and it lapses when the pulse stops); a
     * re-arm keeps a {@code WidenRepel}.
     * <pre>
     * { "Repel": { "Radius": 2, "Outer": 5, "Approach": 6, "Curve": 1.5, "Time": 0.15, "MinSpeed": 3, "For": 0.6 } }
     * </pre>
     * Also {@code Speed}, {@code Gain}, {@code Grow}, {@code SlowFloor}, {@code Up}, {@code NpcScale},
     * {@code Limit}, {@code Constructs}.
     */
    public static final class RepelSpec implements OpSpec
    {
        public static final BuilderCodec<RepelSpec> CODEC = BuilderCodec.builder(RepelSpec.class, RepelSpec::new)
            .append(new KeyedCodec<>("Radius", Formula.CODEC), (s, v) -> s.radius = v, s -> s.radius).add()
            .append(new KeyedCodec<>("Outer", Formula.CODEC), (s, v) -> s.outer = v, s -> s.outer).add()
            .append(new KeyedCodec<>("Approach", Formula.CODEC), (s, v) -> s.approach = v, s -> s.approach).add()
            .append(new KeyedCodec<>("Curve", Formula.CODEC), (s, v) -> s.curve = v, s -> s.curve).add()
            .append(new KeyedCodec<>("Time", Formula.CODEC), (s, v) -> s.time = v, s -> s.time).add()
            .append(new KeyedCodec<>("MinSpeed", Formula.CODEC), (s, v) -> s.minSpeed = v, s -> s.minSpeed).add()
            .append(new KeyedCodec<>("Speed", Formula.CODEC), (s, v) -> s.speed = v, s -> s.speed).add()
            .append(new KeyedCodec<>("Gain", Formula.CODEC), (s, v) -> s.gain = v, s -> s.gain).add()
            .append(new KeyedCodec<>("Grow", Formula.CODEC), (s, v) -> s.grow = v, s -> s.grow).add()
            .append(new KeyedCodec<>("SlowFloor", Formula.CODEC), (s, v) -> s.slowFloor = v, s -> s.slowFloor).add()
            .append(new KeyedCodec<>("Up", Formula.CODEC), (s, v) -> s.up = v, s -> s.up).add()
            .append(new KeyedCodec<>("NpcScale", Formula.CODEC), (s, v) -> s.npcScale = v, s -> s.npcScale).add()
            .append(new KeyedCodec<>("For", Formula.CODEC), (s, v) -> s.seconds = v, s -> s.seconds).add()
            .append(new KeyedCodec<>("Limit", Formula.CODEC), (s, v) -> s.limit = v, s -> s.limit).add()
            .append(new KeyedCodec<>("Constructs", Codec.BOOLEAN), (s, v) -> s.constructs = v, s -> s.constructs).add()
            .build();

        Formula radius, outer, approach, curve, time, minSpeed, speed, gain, grow, slowFloor, up, npcScale, seconds, limit;
        boolean constructs;

        @Override
        public Op link(Linker l)
        {
            Expr wall = l.expr(radius, Expr.of(2f)), out = l.expr(outer, Expr.ZERO), app = l.expr(approach, Expr.of(6f)), cur = l.expr(curve, Expr.ONE);
            Expr tm = l.expr(time, Expr.of(0.15f)), lo = l.expr(minSpeed, Expr.ZERO), hi = l.expr(speed, Expr.ZERO), g = l.expr(gain, Expr.of(0.6f));
            Expr gr = l.expr(grow, Expr.of(3f)), sf = l.expr(slowFloor, Expr.of(0.15f)), u = l.expr(up, Expr.ZERO), ns = l.expr(npcScale, Expr.ZERO);
            Expr life = l.expr(seconds, Expr.ONE), lim = l.expr(limit, Expr.of(16f));
            boolean any = constructs;
            return (TargetOps.PerTarget) (ctx, carrier) ->
            {
                float w = Math.max(0f, wall.eval(ctx)), o = Math.max(0f, out.eval(ctx)), a = Math.max(0f, app.eval(ctx)), c = Math.max(0.05f, cur.eval(ctx));
                float t = Math.max(0.05f, tm.eval(ctx)), mn = Math.max(0f, lo.eval(ctx)), mx = Math.max(0f, hi.eval(ctx));
                float gn = Math.max(0.05f, Math.min(1f, g.eval(ctx))), gw = Math.max(0.1f, gr.eval(ctx)), floor = Math.max(0f, Math.min(1f, sf.eval(ctx)));
                double lift = u.eval(ctx), npc = Math.max(0f, ns.eval(ctx));
                int cap = Math.max(1, Math.round(lim.eval(ctx)));
                long until = ctx.now + Math.max(1L, ctx.ticks(Math.max(0.05f, life.eval(ctx))));
                ctx.sinks().later(store ->
                {
                    if (!carrier.isValid()) return;
                    RepelField field = store.getComponent(carrier, RepelField.getComponentType());
                    if (field == null)
                    {
                        field = new RepelField();
                        store.addComponent(carrier, RepelField.getComponentType(), field);
                    }
                    field.wall = w;
                    field.outer = o;
                    field.approach = a;
                    field.curve = c;
                    field.time = t;
                    field.minSpeed = mn;
                    field.maxSpeed = mx;
                    field.gain = gn;
                    field.grow = gw;
                    field.slowFloor = floor;
                    field.up = lift;
                    field.npcScale = npc;
                    field.limit = cap;
                    field.constructs = any;
                    field.expiresTick = until;
                });
            };
        }
    }

    /**
     * {@code { "WidenRepel": { "By": 1, "Max": 3, "Wrap": true } }}: grows each target's standing field by
     * {@code By} blocks (eased in at its Grow), up to {@code Max} extra; with {@code Wrap} a press at the cap
     * goes back to the base size. A target with no field is left alone, and the block ends when none had one.
     */
    public static final class WidenRepelSpec implements OpSpec
    {
        public static final BuilderCodec<WidenRepelSpec> CODEC = BuilderCodec.builder(WidenRepelSpec.class, WidenRepelSpec::new)
            .append(new KeyedCodec<>("By", Formula.CODEC), (s, v) -> s.by = v, s -> s.by).add()
            .append(new KeyedCodec<>("Max", Formula.CODEC), (s, v) -> s.max = v, s -> s.max).add()
            .append(new KeyedCodec<>("Wrap", Codec.BOOLEAN), (s, v) -> s.wrap = v, s -> s.wrap).add()
            .build();

        Formula by, max;
        boolean wrap;

        @Override
        public Op link(Linker l)
        {
            Expr step = l.expr(by, Expr.ONE), top = l.expr(max, Expr.of(3f));
            boolean cycle = wrap;
            return ctx ->
            {
                boolean any = false;
                for (int i = 0; i < ctx.targetCount(); i++)
                {
                    Ref<EntityStore> carrier = ctx.targetAt(i);
                    RepelField field = carrier != null && carrier.isValid() ? ctx.access.getComponent(carrier, RepelField.getComponentType()) : null;
                    if (field == null) continue;
                    any = true;
                    ctx.target = carrier;
                    float cap = Math.max(0f, top.eval(ctx)), s = step.eval(ctx);
                    float next;
                    if (cycle && s > 0f && field.widenTarget >= cap - 1.0e-3f) next = 0f;
                    else if (cycle && s < 0f && field.widenTarget <= 1.0e-3f) next = cap;
                    else next = Math.max(0f, Math.min(cap, field.widenTarget + s));
                    field.widenTarget = next;
                }
                ctx.target = null;
                return any;
            };
        }
    }

    /** {@code { "EndRepel": {} }}: each target's field comes off now. */
    public static final class EndRepelSpec implements OpSpec
    {
        public static final BuilderCodec<EndRepelSpec> CODEC = BuilderCodec.builder(EndRepelSpec.class, EndRepelSpec::new).build();

        @Override
        public Op link(Linker l)
        {
            return (TargetOps.PerTarget) (ctx, carrier) -> ctx.sinks().later(store ->
            {
                if (carrier.isValid()) store.tryRemoveComponent(carrier, RepelField.getComponentType());
            });
        }
    }

    // ======================== Teleport / Exchange ========================
    /**
     * Moves each target (or {@code Who}) to an anchor at once, through the engine's {@code Teleport}
     * component, so the client is moved rather than rubber-banded. Positions are read when the op runs and
     * written at the flush: two teleports in one hook are a true exchange.
     *
     * <pre>
     * { "Teleport": { "Who": "Self", "To": "Block" } }
     * { "Teleport": { "Who": "Targets", "To": { "From": "Self", "Offset": { "Up": 1 } }, "KeepMomentum": true } }
     * { "Teleport": { "To": { "Look": { "Range": 12, "Pierce": 2, "Clearance": 2 } }, "Face": "Target" } }
     * </pre>
     * {@code Who}: {@code Targets} (default), {@code Self}, {@code Owner}, {@code Caster}. {@code To}: an anchor
     * (unresolved = nothing moves). {@code Face}: turn toward that subject on arrival (else rotations are kept).
     * Arrival stops the body unless {@code KeepMomentum}.
     */
    public static final class TeleportSpec implements OpSpec
    {
        public static final BuilderCodec<TeleportSpec> CODEC = BuilderCodec.builder(TeleportSpec.class, TeleportSpec::new)
            .append(new KeyedCodec<>("Who", Codec.STRING), (s, v) -> s.who = v, s -> s.who).add()
            .append(new KeyedCodec<>("To", RawBsonArrayCodec.INSTANCE), (s, v) -> s.to = v, s -> s.to).add()
            .append(new KeyedCodec<>("Face", Codec.STRING), (s, v) -> s.face = v, s -> s.face).add()
            .append(new KeyedCodec<>("KeepMomentum", Codec.BOOLEAN), (s, v) -> s.keepMomentum = v, s -> s.keepMomentum).add()
            .build();

        String who, face;
        BsonValue to;
        boolean keepMomentum;

        @Override
        public Op link(Linker l)
        {
            if (to == null) l.error("Teleport needs To: where to");
            Anchor dest = Anchor.parse(l, to, Anchor.SELF);
            boolean targets = who == null || "Targets".equals(who);
            int mover = targets ? -1 : subject(l, who, Symbol.S_SELF);
            int facing = face != null ? subject(l, face, Symbol.S_TARGET) : -2;
            boolean keep = keepMomentum;
            return ctx ->
            {
                if (targets)
                {
                    Ref<EntityStore> saved = ctx.target;
                    for (int i = 0; i < ctx.targetCount(); i++)
                    {
                        ctx.target = ctx.targetAt(i);
                        teleport(ctx, ctx.target, dest, facing, keep);
                    }
                    ctx.target = saved;
                }
                else teleport(ctx, ctx.subject(mover), dest, facing, keep);
                return true;
            };
        }
    }

    private static void teleport(EffectContext ctx, @Nullable Ref<EntityStore> who, Anchor dest, int facing, boolean keep)
    {
        if (who == null || !who.isValid()) return;
        Vector3d at = new Vector3d();
        if (!dest.resolve(ctx, at)) return;
        Vector3d look = null;
        if (facing >= -1)
        {
            Ref<EntityStore> f = ctx.subject(facing);
            Vector3d fp = new Vector3d();
            if (f != null && ctx.position(f, fp)) look = fp.sub(at.x, at.y, at.z);
        }
        moveTo(ctx, who, at, look, keep);
    }

    /** Queues one teleport: {@code look} (unnormalised, may be null) turns the body and head toward it. */
    static void moveTo(EffectContext ctx, Ref<EntityStore> who, Vector3d at, @Nullable Vector3d look, boolean keep)
    {
        Vector3d arrival = new Vector3d(at);
        ctx.sinks().later(store ->
        {
            if (!who.isValid()) return;
            TransformComponent transform = store.getComponent(who, TransformComponent.getComponentType());
            if (transform == null) return;
            Rotation3f body = new Rotation3f(transform.getRotation());
            HeadRotation head = store.getComponent(who, HeadRotation.getComponentType());
            Rotation3f aim = new Rotation3f(head != null ? head.getRotation() : transform.getRotation());
            if (look != null && look.lengthSquared() > 1e-6)
            {
                float yaw = (float) Math.atan2(-look.x, -look.z);
                float pitch = (float) Math.atan2(look.y, Math.sqrt(look.x * look.x + look.z * look.z));
                body = new Rotation3f(body.pitch(), yaw, body.roll());
                aim = new Rotation3f(pitch, yaw, aim.roll());
            }
            Teleport teleport = new Teleport(arrival, body).setHeadRotation(aim);
            if (keep) teleport.withoutVelocityReset();
            store.putComponent(who, Teleport.getComponentType(), teleport);
        });
    }

    /**
     * Two bodies trade places: Self and the first target ({@code With: Self}), or the first two targets.
     * Fewer parties than that ends the block. {@code Blocks: "<BlockTypeList>"} also trades the blocks at the
     * two feet cells (as {@code SwapBlock} does, so a marked loose block travels with its pin).
     *
     * <pre>
     * { "Exchange": { "With": "Self" } }
     * { "Exchange": { "Blocks": "Arcane_Loose_Blocks" } }
     * </pre>
     */
    public static final class ExchangeSpec implements OpSpec
    {
        public static final BuilderCodec<ExchangeSpec> CODEC = BuilderCodec.builder(ExchangeSpec.class, ExchangeSpec::new)
            .append(new KeyedCodec<>("With", Codec.STRING), (s, v) -> s.with = v, s -> s.with).add()
            .append(new KeyedCodec<>("Blocks", Codec.STRING), (s, v) -> s.blocks = v, s -> s.blocks).add()
            .append(new KeyedCodec<>("KeepMomentum", Codec.BOOLEAN), (s, v) -> s.keepMomentum = v, s -> s.keepMomentum).add()
            .build();

        String with, blocks;
        boolean keepMomentum;

        @Override
        public Op link(Linker l)
        {
            int partner = with != null ? subject(l, with, Symbol.S_SELF) : -2;
            String list = blocks != null ? l.text(blocks) : null;
            boolean keep = keepMomentum;
            return ctx ->
            {
                Ref<EntityStore> a, b;
                if (partner >= -1)
                {
                    a = ctx.subject(partner);
                    b = ctx.targetCount() > 0 ? ctx.targetAt(0) : null;
                }
                else
                {
                    a = ctx.targetCount() > 0 ? ctx.targetAt(0) : null;
                    b = ctx.targetCount() > 1 ? ctx.targetAt(1) : null;
                }
                Vector3d pa = new Vector3d(), pb = new Vector3d();
                if (a == null || b == null || a.getIndex() == b.getIndex() || !ctx.position(a, pa) || !ctx.position(b, pb)) return false;
                moveTo(ctx, a, pb, null, keep);
                moveTo(ctx, b, pa, null, keep);
                if (list != null) BlockOps.swapCells(ctx, pa, pb, list, true);
                return true;
            };
        }
    }
}
