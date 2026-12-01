package me.antir.abilityframework.builtin.ability7.op;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.map.MapCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.data.bundle.RawBsonArrayCodec;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.asset.A7AbilityAsset;
import me.antir.abilityframework.builtin.ability7.compile.CompiledAbility;
import me.antir.abilityframework.builtin.ability7.compile.CompiledEntity;
import me.antir.abilityframework.builtin.ability7.compile.CompiledMove;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.compile.VarTable;
import me.antir.abilityframework.builtin.ability7.core.Symbols;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.component.CastState;
import me.antir.abilityframework.builtin.ability7.component.Owned;
import me.antir.abilityframework.builtin.ability7.component.OwnedRoster;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.Formula;
import me.antir.abilityframework.builtin.ability7.expr.Node;
import me.antir.abilityframework.builtin.ability7.expr.Symbol;
import me.antir.abilityframework.builtin.ability7.runtime.CastToken;
import me.antir.abilityframework.builtin.ability7.runtime.Casts;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import me.antir.abilityframework.builtin.ability7.runtime.EndReason;
import me.antir.abilityframework.builtin.ability7.runtime.Op;
import me.antir.abilityframework.builtin.ability7.runtime.OwnedApi;
import me.antir.abilityframework.builtin.ability7.runtime.Sinks;
import org.bson.BsonValue;
import org.joml.Vector3d;

import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.Map;

/** Ops about owned entities, vars and the cast itself. */
public final class EntityOps
{
    private EntityOps() {}

    // ======================== Spawn ========================
    /**
     * {@code { "Spawn": "Blue_Seed" }} or
     * {@code { "Spawn": { "Entity": "Blue", "With": { "Damage": "Damage * 2" }, "At": "Self", "Forward": 2, "Up": 1.5, "Ref": "Held" } }}.
     * {@code At: "Targets"} spawns one at each selected target. The entity inherits the cast's charge
     * snapshot; {@code With} formulas run in the spawner's scope, unset params use the entity's defaults.
     * <p>{@code Cap} (default 1) is how many of its {@code Group} (default the entity id) the owner may
     * have alive; past it the oldest is replaced, or with {@code "AtCap": "Fail"} nothing spawns. 0 = no
     * cap. A formula, so a param (and so a modifier) can raise it.
     */
    public static final class SpawnSpec implements OpSpec
    {
        public static final BuilderCodec<SpawnSpec> CODEC = BuilderCodec.builder(SpawnSpec.class, SpawnSpec::new)
            .append(new KeyedCodec<>("Entity", Codec.STRING), (s, v) -> s.entity = v, s -> s.entity).add()
            .append(new KeyedCodec<>("With", new MapCodec<>(Formula.CODEC, LinkedHashMap::new, false)), (s, v) -> s.with = v, s -> s.with).add()
            .append(new KeyedCodec<>("At", RawBsonArrayCodec.INSTANCE), (s, v) -> s.at = v, s -> s.at).add()
            .append(new KeyedCodec<>("State", Codec.STRING), (s, v) -> s.state = v, s -> s.state).add()
            .append(new KeyedCodec<>("Forward", Formula.CODEC), (s, v) -> s.forward = v, s -> s.forward).add()
            .append(new KeyedCodec<>("Up", Formula.CODEC), (s, v) -> s.up = v, s -> s.up).add()
            .append(new KeyedCodec<>("Right", Formula.CODEC), (s, v) -> s.right = v, s -> s.right).add()
            .append(new KeyedCodec<>("Ref", Codec.STRING), (s, v) -> s.ref = v, s -> s.ref).add()
            .append(new KeyedCodec<>("Cap", Formula.CODEC), (s, v) -> s.cap = v, s -> s.cap).add()
            .append(new KeyedCodec<>("Group", Codec.STRING), (s, v) -> s.group = v, s -> s.group).add()
            .append(new KeyedCodec<>("AtCap", Codec.STRING), (s, v) -> s.atCap = v, s -> s.atCap).add()
            .append(new KeyedCodec<>("Steer", Formula.CODEC), (s, v) -> s.steer = v, s -> s.steer).add()
            .append(new KeyedCodec<>("Ring", RawBsonArrayCodec.INSTANCE), (s, v) -> s.ring = v, s -> s.ring).add()
            .build();

        String entity, ref, group, atCap, state;
        BsonValue at, ring;
        Formula cap;
        Map<String, Formula> with = new LinkedHashMap<>();
        Formula forward, up, right, steer;

        @Override
        public Op link(Linker l)
        {
            int index = l.entityIndex(entity);
            String[] names = with.keySet().toArray(String[]::new);
            Expr[] exprs = new Expr[names.length];
            for (int i = 0; i < names.length; i++) exprs[i] = l.expr(with.get(names[i]));
            Anchor anchor = Anchor.parse(l, at, Anchor.SELF);
            int refSlot = ref != null ? l.refSlot(ref) : -1;
            if (atCap != null && !atCap.equals("Replace") && !atCap.equals("Fail")) l.error("AtCap is Replace or Fail");
            SpawnOp op = new SpawnOp(index, names, exprs, anchor,
                l.expr(forward, Expr.ZERO), l.expr(up, Expr.ZERO), l.expr(right, Expr.ZERO), refSlot,
                l.expr(cap, Expr.ONE), group != null ? l.intern(group) : 0, "Fail".equals(atCap));
            op.state = l.text(state);
            op.steer = steer != null ? l.expr(steer) : null;
            if (ring != null) op.ring(l, ring);
            return op;
        }
    }

    /**
     * Holds {@code With} by NAME and maps names to the entity's slots lazily, re-mapping when the
     * entity definition changes (a reload, a swap): cross-asset links stay valid without relinking.
     */
    static final class SpawnOp implements Op
    {
        private static final ThreadLocal<Vector3d> POS = ThreadLocal.withInitial(Vector3d::new);
        private static final ThreadLocal<Vector3d> DIR = ThreadLocal.withInitial(Vector3d::new);

        private final int entityIndex;
        private final String[] names;
        private final Expr[] exprs;
        private final Anchor anchor;
        /** The state it is born in (no OnEnter race with the default state's), or null for its DefaultState. */
        @Nullable
        String state;
        /** Above 0: it faces (and Forward/Right measure along) the way the caster's keys steer, flat; null or no key held: the look. */
        @Nullable
        Expr steer;
        private final Expr forward, up, right;
        private final int refSlot;
        private final Expr cap;
        private final int group;
        private final boolean failAtCap;
        private volatile CompiledEntity mappedFor;
        private volatile int[] slots;

        SpawnOp(int entityIndex, String[] names, Expr[] exprs, Anchor anchor, Expr forward, Expr up, Expr right, int refSlot,
                Expr cap, int group, boolean failAtCap)
        {
            this.cap = cap;
            this.group = group;
            this.failAtCap = failAtCap;
            this.entityIndex = entityIndex;
            this.names = names;
            this.exprs = exprs;
            this.anchor = anchor;
            this.forward = forward;
            this.up = up;
            this.right = right;
            this.refSlot = refSlot;
        }

        @Override
        public boolean run(EffectContext ctx)
        {
            int index = ctx.ability != null ? ctx.ability.swap(entityIndex) : entityIndex;
            CompiledEntity def = Ability7.definitions().entity(index);
            if (def == null) return true;
            int[] map = slotsFor(def);

            if (anchor.perTarget())
            {
                Ref<EntityStore> saved = ctx.target;
                int n = ctx.targetCount();
                for (int i = 0; i < n; i++)
                {
                    ctx.target = ctx.targetAt(i);
                    spawnAt(ctx, def, map);
                }
                ctx.target = saved;
            }
            else spawnAt(ctx, def, map);
            return true;
        }

        private int[] slotsFor(CompiledEntity def)
        {
            if (mappedFor == def) return slots;
            int[] m = new int[names.length];
            for (int i = 0; i < names.length; i++) m[i] = def.paramSlots.getOrDefault(names[i], -1);
            slots = m;
            mappedFor = def;
            return m;
        }

        private void spawnAt(EffectContext ctx, CompiledEntity def, int[] map)
        {
            Vector3d pos = POS.get(), dir = DIR.get();
            if (!anchor.resolve(ctx, pos)) return;
            if (!ctx.facing(ctx.caster, dir))
            {
                dir.set(0, 0, 1);
                ctx.lastYaw = ctx.lastPitch = 0f;
            }
            // Steer: the keys' heading replaces the look, so a Forward offset lands that way and a Travel state flies it.
            if (steer != null && steer.eval(ctx) > 0f && ctx.keysSteered(ctx.caster, dir))
            {
                ctx.lastYaw = (float) Math.atan2(-dir.x, -dir.z);
                ctx.lastPitch = 0f;
            }

            float[] params = new float[def.paramNames.length];
            for (int i = 0; i < params.length; i++) params[i] = def.paramDefault[i].eval(ctx);
            for (int i = 0; i < map.length; i++)
            {
                if (map[i] >= 0) params[map[i]] = exprs[i].eval(ctx);
            }

            double hx = dir.x, hz = dir.z, hl = Math.sqrt(hx * hx + hz * hz);
            if (hl > 1e-4)
            {
                hx /= hl;
                hz /= hl;
            }
            float f = forward.eval(ctx), u = up.eval(ctx), r = right.eval(ctx);
            double bx = pos.x + hx * f - hz * r, by = pos.y + u, bz = pos.z + hz * f + hx * r;
            if (ringCount == null)
            {
                request(ctx, def, params, bx, by, bz, ctx.lastYaw, ctx.lastPitch);
                return;
            }
            // A ring: Count of them evenly round the point on the flat, each facing in to it, out of it, or along the ring.
            int n = Math.max(1, Math.round(ringCount.eval(ctx)));
            double radius = ringRadius.eval(ctx);
            double phase = ctx.random() * Math.PI * 2.0;
            for (int k = 0; k < n; k++)
            {
                double a = phase + k * Math.PI * 2.0 / n, cx = Math.cos(a), cz = Math.sin(a);
                double fx = ringFace == RING_OUT ? cx : ringFace == RING_ALONG ? -cz : -cx;
                double fz = ringFace == RING_OUT ? cz : ringFace == RING_ALONG ? cx : -cz;
                request(ctx, def, k == n - 1 ? params : params.clone(), bx + cx * radius, by, bz + cz * radius,
                    (float) Math.atan2(-fx, -fz), 0f);
            }
        }

        private void request(EffectContext ctx, CompiledEntity def, float[] params, double x, double y, double z, float yaw, float pitch)
        {
            Sinks.SpawnRequest req = ctx.sinks().spawn();
            req.entityIndex = def.index;
            req.owner = ctx.caster;
            req.x = x;
            req.y = y;
            req.z = z;
            req.yaw = yaw;
            req.pitch = pitch;
            req.abilityIndex = ctx.abilityIndex;
            req.moveIndex = ctx.move != null ? ctx.move.index : -1;
            req.level = ctx.level;
            req.castId = ctx.castId;
            // Joined now, not when the flush adopts it: a move that ends this tick must not settle before its spawn exists.
            req.token = ctx.token;
            req.joined = Casts.joinQueued(ctx.token);
            req.charge = ctx.charge;
            req.chargeTime = ctx.chargeTime;
            req.chargeRatio = ctx.chargeRatio;
            req.params = params;
            req.refSlot = refSlot;
            req.instanceSlot = ctx.owned == null ? ctx.slot : -1;
            req.cap = Math.max(0, Math.round(cap.eval(ctx)));
            req.group = group;
            req.failAtCap = failAtCap;
            req.state = state;
        }

        static final int RING_IN = 0, RING_OUT = 1, RING_ALONG = 2;

        /** {@code Ring}: a count, a radius (blocks) and which way each faces. */
        @Nullable
        Expr ringCount;
        Expr ringRadius = Expr.ONE;
        int ringFace = RING_IN;

        /** {@code "Ring": { "Count": 5, "Radius": 5, "Face": "In" | "Out" | "Along" }}. */
        void ring(Linker l, BsonValue spec)
        {
            if (!spec.isDocument())
            {
                l.error("Ring is { Count, Radius, Face }");
                return;
            }
            org.bson.BsonDocument d = spec.asDocument();
            ringCount = l.expr(d.containsKey("Count") ? Formula.from(d.get("Count")) : null, Expr.ONE);
            ringRadius = l.expr(d.containsKey("Radius") ? Formula.from(d.get("Radius")) : null, Expr.ONE);
            String face = d.get("Face") != null && d.get("Face").isString() ? d.get("Face").asString().getValue() : "In";
            ringFace = switch (face)
            {
                case "In" -> RING_IN;
                case "Out" -> RING_OUT;
                case "Along" -> RING_ALONG;
                default ->
                {
                    l.error("Ring.Face is In, Out or Along");
                    yield RING_IN;
                }
            };
        }
    }

    // ======================== Send ========================
    /**
     * {@code { "Send": { "To": "Held", "Event": "Feed" } }},
     * {@code { "Send": { "To": { "Group": "Blue", "Pick": "Newest" }, "Event": "Launch" } }}. {@code To} may also
     * be {@code Targets}, {@code Self} or {@code Owner}. Delivered at the next flush to the entity's
     * {@code On.<Event>}.
     */
    public static final class SendSpec implements OpSpec
    {
        public static final BuilderCodec<SendSpec> CODEC = BuilderCodec.builder(SendSpec.class, SendSpec::new)
            .append(new KeyedCodec<>("To", RawBsonArrayCodec.INSTANCE), (s, v) -> s.to = v, s -> s.to).add()
            .append(new KeyedCodec<>("Event", Codec.STRING), (s, v) -> s.event = v, s -> s.event).add()
            .build();

        BsonValue to;
        String event;

        @Override
        public Op link(Linker l)
        {
            int eventId = l.intern(event);
            Recipients who = Recipients.parse(l, to, "Send");
            return ctx ->
            {
                if (!who.forEach(ctx, r -> ctx.world().send(r, ctx.self, eventId)))
                    Casts.trace("send %s: the named ref is empty (nothing held)", Symbols.name(eventId));
                return true;
            };
        }
    }

    /**
     * Who a {@code To} names: {@code Targets} (default), {@code Self}, {@code Owner}, a named ref on the
     * ability ({@code Held}), or {@code { "Group": "Blue", "Pick": "Newest | Oldest | Held | All" }}.
     */
    record Recipients(int mode, int refSlot, int group)
    {
        static final int TARGETS = 0, SELF = 1, OWNER = 2, REF = 3, NEWEST = 4, OLDEST = 5, ALL = 6;

        static Recipients parse(Linker l, @Nullable BsonValue to, String op)
        {
            if (to == null || to.isNull()) return new Recipients(TARGETS, -1, -1);
            if (to.isString())
            {
                String name = l.text(to.asString().getValue());
                return switch (name)
                {
                    case "Targets" -> new Recipients(TARGETS, -1, -1);
                    case "Self" -> new Recipients(SELF, -1, -1);
                    case "Owner" -> new Recipients(OWNER, -1, -1);
                    default -> new Recipients(REF, l.refSlot(name), -1);
                };
            }
            if (to.isDocument())
            {
                var d = to.asDocument();
                int group = d.isString("Group") ? l.intern(d.getString("Group").getValue()) : -1;
                String pick = d.isString("Pick") ? d.getString("Pick").getValue() : "All";
                if (group < 0) l.error(op + " To needs a Group");
                return switch (pick)
                {
                    case "Newest" -> new Recipients(NEWEST, -1, group);
                    case "Oldest" -> new Recipients(OLDEST, -1, group);
                    case "Held" -> new Recipients(REF, l.refSlot("Held"), group);
                    default -> new Recipients(ALL, -1, group);
                };
            }
            l.error(op + " To is a name or { Group, Pick }");
            return new Recipients(TARGETS, -1, -1);
        }

        /** @return false when a named ref was empty (nothing held), for tracing */
        boolean forEach(EffectContext ctx, java.util.function.Consumer<Ref<EntityStore>> body)
        {
            switch (mode)
            {
                case TARGETS ->
                {
                    for (int i = 0; i < ctx.targetCount(); i++) body.accept(ctx.targetAt(i));
                }
                case SELF -> body.accept(ctx.self);
                case OWNER -> body.accept(ctx.owner);
                case REF ->
                {
                    Ref<EntityStore> r = OwnedApi.ref(ctx, refSlot);
                    if (r == null) return false;
                    body.accept(r);
                }
                default ->
                {
                    OwnedRoster roster = ctx.owner != null && ctx.owner.isValid() ? ctx.access.getComponent(ctx.owner, Ability7.rosterType()) : null;
                    if (roster == null) return true;
                    if (mode == NEWEST || mode == OLDEST)
                    {
                        Ref<EntityStore> r = mode == NEWEST ? roster.newest(group) : roster.oldest(group);
                        if (r != null) body.accept(r);
                    }
                    else for (int i = 0; i < roster.count(); i++)
                    {
                        if (roster.group(i) == group) body.accept(roster.ref(i));
                    }
                }
            }
            return true;
        }
    }

    // ======================== Tell ========================
    /**
     * Reaches into owned entities from outside them (the caster steering what it holds), by name, so one
     * op works whatever entity sits in the slot:
     *
     * <pre>
     * { "Tell": { "To": "Held", "State": "Launched" } }
     * { "Tell": { "To": "Held", "Set": { "Damage": "Damage * 2", "Radius": "Radius + Charge" }, "Life": 6 } }
     * { "Tell": { "To": { "Group": "Blue", "Pick": "All" }, "Vars": { "Fed": 1 }, "Event": "Feed" } }
     * { "Tell": { "To": "Held", "Become": "Blue_Maximum", "AddLife": 2 } }
     * { "Tell": { "To": "Held", "End": "Released" } }
     * </pre>
     * {@code Set} writes params and {@code Vars} vars, both by name (a name the entity lacks is skipped),
     * evaluated in the caller's scope with {@code Target} = the entity. {@code Life} sets the seconds it
     * has left (0 or less: it never lapses), {@code AddLife} adds to them, and {@code MaxLife} caps what
     * either leaves (an entity already past the cap keeps what it has). {@code Become} swaps its definition
     * first, its params coming up as the new file's own, so {@code Set} then writes onto the new one.
     * {@code Ref} files it into the caller's named ref, {@code Unref} takes it out of every ref of the
     * calling ability, and {@code Group} moves it to another roster group (a cap counts it there).
     * Order: Become, Set, Vars, Life, Ref/Unref/Group, State, Event, End.
     */
    public static final class TellSpec implements OpSpec
    {
        public static final BuilderCodec<TellSpec> CODEC = BuilderCodec.builder(TellSpec.class, TellSpec::new)
            .append(new KeyedCodec<>("To", RawBsonArrayCodec.INSTANCE), (s, v) -> s.to = v, s -> s.to).add()
            .append(new KeyedCodec<>("State", Codec.STRING), (s, v) -> s.state = v, s -> s.state).add()
            .append(new KeyedCodec<>("Set", new MapCodec<>(Formula.CODEC, LinkedHashMap::new, false)), (s, v) -> s.set = v, s -> s.set).add()
            .append(new KeyedCodec<>("Vars", new MapCodec<>(Formula.CODEC, LinkedHashMap::new, false)), (s, v) -> s.vars = v, s -> s.vars).add()
            .append(new KeyedCodec<>("Life", Formula.CODEC), (s, v) -> s.life = v, s -> s.life).add()
            .append(new KeyedCodec<>("AddLife", Formula.CODEC), (s, v) -> s.addLife = v, s -> s.addLife).add()
            .append(new KeyedCodec<>("Become", Codec.STRING), (s, v) -> s.become = v, s -> s.become).add()
            .append(new KeyedCodec<>("Event", Codec.STRING), (s, v) -> s.event = v, s -> s.event).add()
            .append(new KeyedCodec<>("End", Codec.STRING), (s, v) -> s.end = v, s -> s.end).add()
            .append(new KeyedCodec<>("MaxLife", Formula.CODEC), (s, v) -> s.maxLife = v, s -> s.maxLife).add()
            .append(new KeyedCodec<>("Ref", Codec.STRING), (s, v) -> s.ref = v, s -> s.ref).add()
            .append(new KeyedCodec<>("Unref", Codec.BOOLEAN), (s, v) -> s.unref = v, s -> s.unref).add()
            .append(new KeyedCodec<>("Group", Codec.STRING), (s, v) -> s.group = v, s -> s.group).add()
            .build();

        BsonValue to;
        String state, become, event, end, ref, group;
        boolean unref;
        Map<String, Formula> set = new LinkedHashMap<>(), vars = new LinkedHashMap<>();
        Formula life, addLife, maxLife;

        @Override
        public Op link(Linker l)
        {
            Recipients who = Recipients.parse(l, to, "Tell");
            String[] setNames = set.keySet().toArray(String[]::new);
            Expr[] setExprs = new Expr[setNames.length];
            for (int i = 0; i < setNames.length; i++) setExprs[i] = l.expr(set.get(setNames[i]));
            String[] varNames = vars.keySet().toArray(String[]::new);
            Expr[] varExprs = new Expr[varNames.length];
            for (int i = 0; i < varNames.length; i++) varExprs[i] = l.expr(vars.get(varNames[i]));
            EndReason reason = null;
            if (end != null)
            {
                reason = EndReason.byName(end);
                if (reason == null) l.error("unknown end reason '" + end + "'");
            }
            return new TellOp(who, l.text(state), setNames, setExprs, varNames, varExprs, l.optionalExpr(life), l.optionalExpr(addLife),
                l.optionalExpr(maxLife), become != null ? l.entityIndex(become) : -1, event != null ? l.intern(event) : -1, reason,
                ref != null ? l.refSlot(l.text(ref)) : -1, unref, group != null ? l.intern(group) : 0);
        }
    }

    record TellOp(Recipients who, @Nullable String state, String[] setNames, Expr[] setExprs, String[] varNames, Expr[] varExprs,
                  @Nullable Expr life, @Nullable Expr addLife, @Nullable Expr maxLife, int become, int event, @Nullable EndReason end,
                  int refSlot, boolean unref, int group) implements Op
    {
        @Override
        public boolean run(EffectContext ctx)
        {
            Ref<EntityStore> saved = ctx.target;
            boolean any = who.forEach(ctx, r -> tell(ctx, r));
            ctx.target = saved;
            if (!any) Casts.trace("tell: the named ref is empty (nothing held)");
            return true;
        }

        private void tell(EffectContext ctx, Ref<EntityStore> r)
        {
            if (r == null || !r.isValid()) return;
            Owned o = ctx.access.getComponent(r, Ability7.ownedType());
            if (o == null || o.def == null || !o.live()) return;
            ctx.target = r;
            if (become >= 0) OwnedApi.become(ctx, r, o, become, false);
            CompiledEntity def = o.def;
            for (int i = 0; i < setNames.length; i++)
            {
                int slot = def.paramSlots.getOrDefault(setNames[i], -1);
                if (slot >= 0 && slot < o.params.length) o.params[slot] = setExprs[i].eval(ctx);
            }
            for (int i = 0; i < varNames.length; i++)
            {
                int slot = def.varSlots.getOrDefault(varNames[i], -1);
                if (slot < 0 || slot >= o.vars.length) continue;
                o.vars[slot] = def.vars != null ? def.vars.clamp(slot, varExprs[i].eval(ctx)) : varExprs[i].eval(ctx);
                touch(o, slot, ctx.now);
            }
            long before = o.endTick;
            if (life != null)
            {
                float s = life.eval(ctx);
                o.endTick = s > 0f ? ctx.now + Math.max(1L, ctx.ticks(s)) : Long.MAX_VALUE;
            }
            if (addLife != null && o.endTick != Long.MAX_VALUE) o.endTick = Math.max(ctx.now + 1, o.endTick + Math.round(addLife.eval(ctx) * ctx.tps));
            if (maxLife != null && o.endTick != Long.MAX_VALUE)
            {
                long cap = ctx.now + Math.max(1L, ctx.ticks(maxLife.eval(ctx)));
                if (o.endTick > cap) o.endTick = Math.max(cap, Math.min(before, o.endTick));
            }
            refile(ctx, r, o, refSlot, unref, group);
            if (state != null)
            {
                int index = o.def.stateIndex(state);
                if (index >= 0) OwnedApi.setState(ctx, r, o, index);
                else Casts.trace("tell: %s has no state %s", o.def.id, state);
            }
            if (event >= 0) ctx.world().send(r, ctx.self, event);
            if (end != null) OwnedApi.end(ctx.access, r, end);
        }
    }

    /** An entity var was written: its {@code Decay} waits {@code DecayDelay} from now. */
    static void touch(Owned o, int slot, long now)
    {
        if (o.varTouched == null || o.varTouched.length != o.vars.length) o.varTouched = new long[o.vars.length];
        if (slot >= 0 && slot < o.varTouched.length) o.varTouched[slot] = now;
    }

    /**
     * Re-files a told entity: into the caller's named ref, out of every ref of the calling ability, or
     * into another roster group (where caps and GroupCount now count it). Works on an entity of the very
     * cast doing the telling, which {@code Seize} leaves alone.
     */
    static void refile(EffectContext ctx, Ref<EntityStore> r, Owned o, int refSlot, boolean unref, int group)
    {
        if (unref && ctx.instance != null)
        {
            Ref<EntityStore>[] refs = ctx.instance.refs;
            for (int i = 0; i < refs.length; i++)
            {
                if (OwnedRoster.same(refs[i], r)) refs[i] = null;
            }
        }
        if (refSlot >= 0 && ctx.instance != null && refSlot < ctx.instance.refs.length) ctx.instance.refs[refSlot] = r;
        if (group != 0 && group != o.group && o.ownerRef != null && o.ownerRef.isValid())
        {
            OwnedRoster roster = ctx.access.getComponent(o.ownerRef, Ability7.rosterType());
            if (roster != null)
            {
                roster.remove(r);
                roster.add(r, group);
            }
            o.group = group;
        }
        if ((unref || refSlot >= 0 || group != 0) && ctx.set != null) ctx.set.markDirty(AbilitySet.DIRTY_BIND);
    }

    // ======================== SetVar / AddVar ========================
    /**
     * {@code { "SetVar": { "Charge": 0 } }}, {@code { "AddVar": { "Charge": 1 } }}: the running instance's or
     * entity's vars, clamped to the var's Min..Max. On an ability instance a var outlives the cast, so
     * this is how a cast banks something (a chant, an Output) for the next one.
     */
    public static final class VarSpec implements OpSpec
    {
        public static final BuilderCodec<VarSpec> SET_CODEC = BuilderCodec.builder(VarSpec.class, VarSpec::new)
            .append(new KeyedCodec<>("Vars", new MapCodec<>(Formula.CODEC, LinkedHashMap::new, false)), (s, v) -> s.vars = v, s -> s.vars).add()
            .build();
        public static final BuilderCodec<VarSpec> ADD_CODEC = BuilderCodec.builder(VarSpec.class, VarSpec::adder)
            .append(new KeyedCodec<>("Vars", new MapCodec<>(Formula.CODEC, LinkedHashMap::new, false)), (s, v) -> s.vars = v, s -> s.vars).add()
            .build();

        Map<String, Formula> vars = new LinkedHashMap<>();
        boolean add;

        static VarSpec adder()
        {
            VarSpec s = new VarSpec();
            s.add = true;
            return s;
        }

        @Override
        public Op link(Linker l)
        {
            int n = vars.size();
            int[] slots = new int[n];
            Expr[] exprs = new Expr[n];
            int i = 0;
            for (Map.Entry<String, Formula> e : vars.entrySet())
            {
                Node node = l.scope().resolve(e.getKey(), Symbol.S_SELF);
                if (node instanceof Node.Sym sym && sym.symbol().kind() == Symbol.K_VAR) slots[i] = sym.symbol().index();
                else
                {
                    l.error("'" + e.getKey() + "' is not a var here");
                    slots[i] = -1;
                }
                exprs[i] = l.expr(e.getValue());
                i++;
            }
            boolean adding = add;
            return ctx ->
            {
                float[] v = ctx.vars;
                VarTable table = ctx.owned != null ? (ctx.entity != null ? ctx.entity.vars : null) : (ctx.ability != null ? ctx.ability.vars : null);
                long[] touched = ctx.owned == null && ctx.instance != null ? ctx.instance.varTouched : null;
                for (int k = 0; k < slots.length; k++)
                {
                    int s = slots[k];
                    if (s < 0 || s >= v.length) continue;
                    float x = exprs[k].eval(ctx);
                    float next = adding ? v[s] + x : x;
                    v[s] = table != null ? table.clamp(s, next) : next;
                    if (touched != null && s < touched.length) touched[s] = ctx.now;
                    else if (ctx.owned != null) touch(ctx.owned, s, ctx.now);
                }
                if (touched != null) ctx.instance.wakeUpkeep();
                if (ctx.owned == null && ctx.set != null) ctx.set.markDirty(AbilitySet.DIRTY_BIND);
                return true;
            };
        }
    }

    // ======================== SetState ========================
    /** {@code { "SetState": "Launched" }}: an owned entity's state; runs that state's OnEnter. */
    public static final class SetStateSpec implements OpSpec
    {
        public static final BuilderCodec<SetStateSpec> CODEC = BuilderCodec.builder(SetStateSpec.class, SetStateSpec::new)
            .append(new KeyedCodec<>("State", Codec.STRING), (s, v) -> s.state = v, s -> s.state).add()
            .build();

        String state;

        @Override
        public Op link(Linker l)
        {
            Node node = l.scope().resolve(l.text(state), Symbol.S_SELF);
            if (!(node instanceof Node.Num num))
            {
                l.error("'" + state + "' is not a state of this entity");
                return ctx -> true;
            }
            int index = (int) num.value();
            return ctx ->
            {
                if (ctx.owned != null) OwnedApi.setState(ctx, ctx.self, ctx.owned, index);
                return true;
            };
        }
    }

    // ======================== End / Recall / Become ========================
    /**
     * {@code { "End": "Expired" }}: inside an entity ends the entity; inside a cast ends the cast
     * (default {@code Completed}). The rest of the hook does not run, later blocks included.
     */
    public static final class EndSpec implements OpSpec
    {
        public static final BuilderCodec<EndSpec> CODEC = BuilderCodec.builder(EndSpec.class, EndSpec::new)
            .append(new KeyedCodec<>("Reason", Codec.STRING), (s, v) -> s.reason = v, s -> s.reason).add()
            .build();

        String reason;

        @Override
        public Op link(Linker l)
        {
            EndReason r = reason != null ? EndReason.byName(reason) : null;
            if (reason != null && r == null) l.error("unknown end reason '" + reason + "'");
            return ctx ->
            {
                if (ctx.owned != null) OwnedApi.end(ctx.access, ctx.self, r != null ? r : EndReason.Expired);
                else if (ctx.lane >= 0) Casts.end(ctx.store, ctx.access, ctx.caster, ctx.lane, r != null ? r : EndReason.Completed);
                ctx.halted = true;
                return false;
            };
        }
    }

    /**
     * {@code { "Dispel": { "Labels": ["Technique"] } }}: ends each target's casts outright, each one whole: a
     * caster's running moves, and an owned entity's cast with every entity that cast set going (the Blue
     * the projectile was fired from, the projectile's own spawns), wherever they are. {@code Labels} keeps
     * it to casts by abilities with any of those labels; {@code Reason} (default {@code Dispelled}) is what
     * their {@code OnEnd} hooks see. An entity spawned outside any cast ends alone.
     */
    public static final class DispelSpec implements OpSpec
    {
        public static final BuilderCodec<DispelSpec> CODEC = BuilderCodec.builder(DispelSpec.class, DispelSpec::new)
            .append(new KeyedCodec<>("Labels", Codec.STRING_ARRAY), (s, v) -> s.labels = v, s -> s.labels).add()
            .append(new KeyedCodec<>("Reason", Codec.STRING), (s, v) -> s.reason = v, s -> s.reason).add()
            .build();

        String[] labels;
        String reason;

        @Override
        public Op link(Linker l)
        {
            EndReason r = reason != null ? EndReason.byName(reason) : EndReason.Dispelled;
            if (r == null)
            {
                l.error("unknown end reason '" + reason + "'");
                r = EndReason.Dispelled;
            }
            EndReason why = r;
            long only = labels != null ? Symbols.exactMask(labels) : 0L;
            return (TargetOps.PerTarget) (ctx, t) ->
            {
                Owned o = ctx.access.getComponent(t, Ability7.ownedType());
                if (o != null)
                {
                    if (o.token != null) dispel(ctx, o.token, only, why);
                    else if (only == 0L || (o.labelMask & only) != 0L) OwnedApi.end(ctx.access, t, why);
                }
                CastState cast = ctx.access.getComponent(t, Ability7.castStateType());
                if (cast == null) return;
                for (CastState.Lane lane : cast.lanes)
                {
                    if (lane.token != null) dispel(ctx, lane.token, only, why);
                }
            };
        }

        private static void dispel(EffectContext ctx, CastToken token, long only, EndReason why)
        {
            if (only == 0L || (token.labelMask & only) != 0L) Casts.dispel(ctx.store, ctx.access, token, why);
        }
    }

    /**
     * {@code { "Seize": { "Labels": ["Technique"], "Become": "A7_Red_Turned", "State": "Return" } }}: takes each
     * targeted owned entity into this cast, as if this cast had spawned it. It leaves its owner's roster and
     * cast (so dispelling theirs no longer touches it, and their OnSettled stops waiting on it), answers this
     * cast's dispel, credits this ability, and joins roster {@code Group} (default: keeps its own). What it
     * does next is data and is re-pointed in place: {@code Become} swaps its definition, {@code State} sends
     * it to a state (a Travel state re-aims along the new owner's look), and it is sent {@code Seized} from
     * its new owner for an {@code On.Seized} of its own. Applied at the flush; {@code Labels} filters on
     * the casting ability's labels, as {@code Dispel} does.
     */
    public static final class SeizeSpec implements OpSpec
    {
        public static final BuilderCodec<SeizeSpec> CODEC = BuilderCodec.builder(SeizeSpec.class, SeizeSpec::new)
            .append(new KeyedCodec<>("Labels", Codec.STRING_ARRAY), (s, v) -> s.labels = v, s -> s.labels).add()
            .append(new KeyedCodec<>("Become", Codec.STRING), (s, v) -> s.become = v, s -> s.become).add()
            .append(new KeyedCodec<>("State", Codec.STRING), (s, v) -> s.state = v, s -> s.state).add()
            .append(new KeyedCodec<>("Group", Codec.STRING), (s, v) -> s.group = v, s -> s.group).add()
            .build();

        String[] labels;
        String become, state, group;

        @Override
        public Op link(Linker l)
        {
            long only = labels != null ? Symbols.exactMask(labels) : 0L;
            int into = become != null ? l.entityIndex(become) : -1;
            int g = group != null ? l.intern(group) : 0;
            String next = l.text(state);
            return (TargetOps.PerTarget) (ctx, t) ->
            {
                if (ctx.caster == null) return;
                Owned o = ctx.access.getComponent(t, Ability7.ownedType());
                if (o == null || !o.live() || o.token == ctx.token) return;
                long mask = o.token != null ? o.token.labelMask : o.labelMask;
                if (only != 0L && (mask & only) == 0L) return;
                ctx.sinks().seize(new Sinks.Seize(t, ctx.caster, ctx.token, Casts.joinQueued(ctx.token), ctx.castId, ctx.abilityIndex, ctx.level, g, into, next));
            };
        }
    }

    /** {@code { "Recall": "Blue" }}: ends every entity of that roster group the owner has, with {@code Recalled}. */
    public static final class RecallSpec implements OpSpec
    {
        public static final BuilderCodec<RecallSpec> CODEC = BuilderCodec.builder(RecallSpec.class, RecallSpec::new)
            .append(new KeyedCodec<>("Group", Codec.STRING), (s, v) -> s.group = v, s -> s.group).add()
            .build();

        String group;

        @Override
        public Op link(Linker l)
        {
            int g = l.intern(group);
            return ctx ->
            {
                OwnedApi.endGroup(ctx.access, ctx.owner, g, EndReason.Recalled);
                return true;
            };
        }
    }

    /** {@code { "Become": "Blue_Overcharged" }}: same entity, new definition; keeps charge, vars and lifetime. */
    public static final class BecomeSpec implements OpSpec
    {
        public static final BuilderCodec<BecomeSpec> CODEC = BuilderCodec.builder(BecomeSpec.class, BecomeSpec::new)
            .append(new KeyedCodec<>("Entity", Codec.STRING), (s, v) -> s.entity = v, s -> s.entity).add()
            .build();

        String entity;

        @Override
        public Op link(Linker l)
        {
            int index = l.entityIndex(entity);
            return ctx ->
            {
                if (ctx.owned != null) OwnedApi.become(ctx, ctx.self, ctx.owned, index);
                return true;
            };
        }
    }

    // ======================== Cooldown ========================
    /**
     * {@code { "Cooldown": { "Seconds": 5, "Ability": "Pull_Orb", "Move": "Cast" } }} locks for at least that
     * long (never shortening a longer lock; a pool is emptied and refills whole when it ends);
     * {@code "Add": -2} shortens one instead (a pool's next charge too). Which abilities:
     * {@code Ability} (by id), {@code Labels} (any ability carrying one), {@code Others: true} (every
     * learned ability but this one), else the running one. {@code Move} limits it to one move by name.
     * <p>{@code "Step": 1} banks {@code Add} and pays it out in whole steps, so a timer being shortened
     * visibly loses a second at a time instead of running a little fast. The bank only fills while
     * something in scope is locked.
     * <p>{@code "Consume": 1} spends the running move's own cooldown or pool charge now (or the {@code Move}'s
     * of the running or named ability), scaled by the value: what activation does for a move with
     * {@code CooldownAt: Manual}, written where the hook knows the cast really happened.
     */
    public static final class CooldownSpec implements OpSpec
    {
        public static final BuilderCodec<CooldownSpec> CODEC = BuilderCodec.builder(CooldownSpec.class, CooldownSpec::new)
            .append(new KeyedCodec<>("Seconds", Formula.CODEC), (s, v) -> s.seconds = v, s -> s.seconds).add()
            .append(new KeyedCodec<>("Add", Formula.CODEC), (s, v) -> s.add = v, s -> s.add).add()
            .append(new KeyedCodec<>("Ability", Codec.STRING), (s, v) -> s.ability = v, s -> s.ability).add()
            .append(new KeyedCodec<>("Labels", Codec.STRING_ARRAY), (s, v) -> s.labels = v, s -> s.labels).add()
            .append(new KeyedCodec<>("Others", Codec.BOOLEAN), (s, v) -> s.others = v, s -> s.others).add()
            .append(new KeyedCodec<>("Move", Codec.STRING), (s, v) -> s.move = v, s -> s.move).add()
            .append(new KeyedCodec<>("Step", Formula.CODEC), (s, v) -> s.step = v, s -> s.step).add()
            .append(new KeyedCodec<>("Consume", Formula.CODEC), (s, v) -> s.consume = v, s -> s.consume).add()
            .build();

        Formula seconds, add, step, consume;
        String ability, move;
        String[] labels;
        Boolean others;

        @Override
        public Op link(Linker l)
        {
            int abilityIndex = -1;
            if (ability != null)
            {
                abilityIndex = A7AbilityAsset.getAssetMap().getIndex(ability);
                if (abilityIndex < 0 || abilityIndex == Integer.MIN_VALUE) l.error("unknown ability '" + ability + "'");
            }
            long labelMask = labels != null ? Symbols.exactMask(labels) : 0L;
            boolean everyOther = Boolean.TRUE.equals(others);
            int scopes = (ability != null ? 1 : 0) + (labels != null ? 1 : 0) + (everyOther ? 1 : 0);
            if (scopes > 1) l.error("pick one of Ability, Labels or Others");
            Expr set = l.optionalExpr(seconds);
            Expr delta = l.optionalExpr(add);
            Expr stepBy = l.optionalExpr(step);
        Expr spend = l.optionalExpr(consume);
            if (stepBy != null && delta == null) l.error("Step banks Add; give it an Add");
            int bank = stepBy != null ? l.bankSlot() : -1;
            int target = abilityIndex;
            String moveName = move;
            return ctx ->
            {
                AbilitySet s = ctx.set;
                if (s == null) return true;
                if (spend != null) consume(ctx, s, target, moveName, spend.eval(ctx));
                if (set != null) each(ctx, s, target, labelMask, everyOther, moveName, (inst, m) -> Casts.lockFor(inst, inst.resolved.moves[m], m, ctx.ticks(set.eval(ctx)), ctx.now));
                if (delta != null) shift(ctx, s, target, labelMask, everyOther, moveName, delta.eval(ctx), stepBy, bank);
                s.markDirty(AbilitySet.DIRTY_BIND);
                return true;
            };
        }

        private static void consume(EffectContext ctx, AbilitySet s, int target, @Nullable String moveName, float fraction)
        {
            int slot = target >= 0 ? s.slotOf(target) : ctx.slot;
            if (slot < 0 || fraction <= 0f) return;
            AbilitySet.Instance inst = s.get(slot);
            if (inst.resolved == null) return;
            int move = moveName != null ? inst.resolved.moveIndex(moveName) : (slot == ctx.slot && ctx.move != null ? ctx.move.index : -1);
            Casts.consume(ctx, inst, move, fraction);
        }

        private static void shift(EffectContext ctx, AbilitySet s, int target, long labelMask, boolean others, @Nullable String moveName,
                                  float seconds, @Nullable Expr stepBy, int bank)
        {
            if (stepBy != null)
            {
                float[] banks = ctx.owned == null && ctx.instance != null ? ctx.instance.banks : null;
                if (banks == null || bank < 0 || bank >= banks.length) return;
                // Nothing locked: nothing to bank against, so the remainder does not hoard.
                if (!anyLocked(ctx, s, target, labelMask, others, moveName))
                {
                    banks[bank] = 0f;
                    return;
                }
                float size = Math.abs(stepBy.eval(ctx));
                banks[bank] += seconds;
                if (size <= 0f) return;
                float whole = (int) (banks[bank] / size) * size;
                if (whole == 0f) return;
                banks[bank] -= whole;
                seconds = whole;
            }
            long ticks = Math.round(seconds * ctx.tps);
            if (ticks == 0L) return;
            each(ctx, s, target, labelMask, others, moveName, (inst, m) ->
            {
                CompiledMove mv = inst.resolved.moves[m];
                if (ticks < 0L) Casts.shiftLockout(inst, mv, m, ticks, ctx.now);
                else if (mv.charges <= 0) inst.readyTick[m] = Math.max(inst.readyTick[m], ctx.now) + ticks;
                else if (inst.poolNextTick[m] > 0) inst.poolNextTick[m] += ticks;
            });
        }

        private static boolean anyLocked(EffectContext ctx, AbilitySet s, int target, long labelMask, boolean others, @Nullable String moveName)
        {
            boolean[] found = { false };
            each(ctx, s, target, labelMask, others, moveName, (inst, m) ->
            {
                CompiledMove mv = inst.resolved.moves[m];
                if (mv.charges > 0 ? inst.poolNextTick[m] > ctx.now : inst.readyTick[m] > ctx.now) found[0] = true;
            });
            return found[0];
        }

        @FunctionalInterface
        private interface MoveVisitor
        {
            void visit(AbilitySet.Instance inst, int move);
        }

        /** Every move in scope: by ability, by label, every other ability, else the running one. */
        private static void each(EffectContext ctx, AbilitySet s, int target, long labelMask, boolean others, @Nullable String moveName, MoveVisitor visitor)
        {
            for (int i = 0; i < s.count(); i++)
            {
                AbilitySet.Instance inst = s.get(i);
                CompiledAbility ab = inst.resolved;
                if (ab == null) continue;
                boolean hit;
                if (target >= 0) hit = inst.abilityIndex == target;
                else if (labelMask != 0L) hit = (ab.labelMask & labelMask) != 0L;
                else if (others) hit = i != ctx.slot;
                else hit = i == ctx.slot;
                if (!hit) continue;
                int only = moveName != null ? ab.moveIndex(moveName) : -1;
                for (int m = 0; m < ab.moves.length && m < inst.readyTick.length; m++)
                {
                    if (only < 0 || m == only) visitor.visit(inst, m);
                }
            }
        }
    }
}
