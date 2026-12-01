package me.antir.abilityframework.builtin.ability7.compile;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.asset.A7EntityAsset;
import me.antir.abilityframework.builtin.ability7.asset.MergeDoc;
import me.antir.abilityframework.builtin.ability7.core.Symbols;
import me.antir.abilityframework.builtin.ability7.expr.Builtins;
import me.antir.abilityframework.builtin.ability7.expr.DepClass;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.Formula;
import me.antir.abilityframework.builtin.ability7.expr.Scope;
import me.antir.abilityframework.builtin.ability7.expr.Scopes;
import me.antir.abilityframework.builtin.ability7.expr.Symbol;
import me.antir.abilityframework.builtin.ability7.ext.AbilityExtensions;
import me.antir.abilityframework.builtin.ability7.runtime.EndReason;
import me.antir.abilityframework.builtin.ability7.runtime.Hook;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Entity asset to {@link CompiledEntity}. */
final class EntityCompiler
{
    /** The ledger rows a persisted structure saves with its chunk (zstd-compressed with it). */
    private static final int PERSISTED_ROWS = 1 << 20;

    private final Definitions defs;
    private final A7EntityAsset asset;
    private final int index;
    private final List<String> errors;
    private Linker linker;
    private CompiledEntity.Builder b;

    EntityCompiler(Definitions defs, A7EntityAsset asset, int index, List<String> errors)
    {
        this.defs = defs;
        this.asset = asset;
        this.index = index;
        this.errors = errors;
    }

    CompiledEntity compile()
    {
        Builtins builtins = defs.builtins();
        b = new CompiledEntity.Builder();
        b.index = index;
        b.id = asset.getId();
        b.labels = asset.labels();
        b.labelMask = Symbols.labelMask(b.labels);

        // Defaults run in the SPAWNER's frame (Level, Charge of the cast), so only built-ins are in scope.
        Linker spawnSide = new Linker("Entity " + asset.getId(), builtins, errors, null);
        Object2IntOpenHashMap<String> params = new Object2IntOpenHashMap<>();
        params.defaultReturnValue(-1);
        List<String> paramNames = new ArrayList<>();
        List<Expr> defaults = new ArrayList<>();
        spawnSide.push("Params");
        for (Map.Entry<String, BsonValue> e : asset.params().entrySet())
        {
            if (e.getKey().startsWith("$")) continue;
            if (Builtins.isReserved(e.getKey())) spawnSide.error("param '" + e.getKey() + "' shadows a built-in");
            params.put(e.getKey(), paramNames.size());
            paramNames.add(e.getKey());
            defaults.add(spawnSide.expr(Formula.from(e.getValue())));
        }
        spawnSide.pop();
        b.paramSlots = params;
        b.paramNames = paramNames.toArray(String[]::new);
        b.paramDefault = defaults.toArray(Expr[]::new);

        Object2IntOpenHashMap<String> vars = new Object2IntOpenHashMap<>();
        vars.defaultReturnValue(-1);
        spawnSide.push("Vars");
        b.vars = VarTable.read(asset.vars(), spawnSide, vars);
        spawnSide.pop();
        b.varSlots = vars;

        // ---- states ----
        BsonDocument states = asset.states();
        List<String> stateNames = new ArrayList<>();
        for (Map.Entry<String, BsonValue> e : states.entrySet())
        {
            if (e.getKey().startsWith("$")) continue;
            if (!e.getValue().isNull()) stateNames.add(e.getKey());
        }
        if (stateNames.isEmpty()) stateNames.add("Default");
        b.states = stateNames.toArray(String[]::new);
        String def = asset.defaultState();
        b.defaultState = def == null ? 0 : Math.max(0, stateNames.indexOf(def));
        if (def != null && !stateNames.contains(def)) spawnSide.error("DefaultState '" + def + "' is not one of " + stateNames);

        Scope scope = Scopes.slots(params, Symbol.K_PARAM, DepClass.CAST)
            .then(Scopes.slots(vars, Symbol.K_VAR, DepClass.LIVE))
            .then(Scopes.states(b.states))
            .then(builtins);
        linker = new Linker("Entity " + asset.getId(), scope, errors, null);

        body();
        b.lifetime = asset.lifetime() != null ? linker.expr(asset.lifetime()) : null;
        b.endOnOwnerDeath = asset.endOnOwnerDeath();
        b.persist = asset.persist();
        String away = asset.ownerAway();
        b.ownerAway = away == null || away.equals("End") ? CompiledEntity.OwnerAway.END
            : away.equals("Wait") ? CompiledEntity.OwnerAway.WAIT : away.equals("Host") ? CompiledEntity.OwnerAway.HOST : null;
        if (b.ownerAway == null)
        {
            linker.error("OwnerAway is End, Wait or Host (got \"" + away + "\")");
            b.ownerAway = CompiledEntity.OwnerAway.END;
        }
        b.ownerAwaySeconds = Math.max(0f, asset.ownerAwaySeconds());
        area(asset.area());
        linker.push("Structure");
        b.structure = me.antir.abilityframework.builtin.ability7.world.EntityStructure.compile(asset.getId(), asset.structure(), asset.names(),
            linker, b.paramSlots.getInt("Formation"));
        linker.pop();
        pool(asset.pool());
        // A saved structure keeps standing through a load, with its whole ledger (a dome is tens of thousands of rows).
        if (b.persist && b.structure != null) b.structure.definition.persistOnCarrier(PERSISTED_ROWS);
        perState(states);
        components(asset.components());
        b.onSpawn = hook("OnSpawn", asset.onSpawn());
        onEnd(asset.onEnd());
        return b.build();
    }

    private Hook hook(String name, @Nullable BsonValue v)
    {
        linker.push(name);
        Hook h = linker.hook(v);
        linker.pop();
        return h;
    }

    private void onEnd(BsonDocument doc)
    {
        b.onEnd = new Hook[EndReason.COUNT];
        for (Map.Entry<String, BsonValue> e : doc.entrySet())
        {
            if (e.getKey().startsWith("$")) continue;
            Hook h = hook("OnEnd." + e.getKey(), e.getValue());
            switch (e.getKey())
            {
                case "Any" -> b.onEndAny = h;
                case "Success" -> b.onEndSuccess = h;
                case "Cancel" -> b.onEndCancel = h;
                default ->
                {
                    EndReason r = EndReason.byName(e.getKey());
                    if (r == null) linker.error("OnEnd: unknown reason '" + e.getKey() + "'");
                    else b.onEnd[r.ordinal()] = h;
                }
            }
        }
    }

    // ======================== BODY ========================
    /** At most one of {@code Model}, {@code Npc}, {@code Projectile}; each a name or an object naming it. */
    private void body()
    {
        BsonValue model = asset.model(), npc = asset.npc(), projectile = asset.projectile();
        int sources = (model != null ? 1 : 0) + (npc != null ? 1 : 0) + (projectile != null ? 1 : 0);
        if (sources > 1) linker.error("an entity has at most one body: Model, Npc or Projectile");
        if (model != null)
        {
            // { "Hitbox": 0.4 } with no Asset: an invisible, unnetworked body sweeps and rays still find (a pin).
            BsonValue box = model.isDocument() ? model.asDocument().get("Hitbox") : null;
            if (box != null)
            {
                if (box.isNumber()) b.hitbox = (float) Math.max(0.05, box.asNumber().doubleValue());
                else linker.error("Model.Hitbox is a number (the box's half-width)");
            }
            if (box != null && !model.asDocument().containsKey("Asset") && !model.asDocument().containsKey("Variants")) return;
            b.body = CompiledEntity.BodyKind.MODEL;
            if (model.isDocument() && model.asDocument().containsKey("Variants"))
            {
                variants(model.asDocument());
                return;
            }
            b.model = bodyName("Model", model, "Asset");
        }
        else if (npc != null)
        {
            b.body = CompiledEntity.BodyKind.NPC;
            b.npcRole = bodyName("Npc", npc, "Role");
        }
        else if (projectile != null)
        {
            b.body = CompiledEntity.BodyKind.PROJECTILE;
            b.projectile = bodyName("Projectile", projectile, "Config");
        }
    }

    @Nullable
    private String bodyName(String kind, BsonValue v, String field)
    {
        if (v.isString()) return v.asString().getValue();
        if (!v.isDocument())
        {
            linker.error(kind + " is a name or { \"" + field + "\": ... }");
            return null;
        }
        linker.push(kind);
        Doc d = new Doc(v.asDocument(), linker);
        String name = d.str(field);
        if (name == null) linker.error(kind + " needs " + field);
        if (!kind.equals("Projectile")) b.scale = linker.expr(d.formula("Scale"), Expr.ONE);
        if (kind.equals("Model"))
        {
            d.raw("Hitbox");
            b.roll = linker.expr(d.formula("Roll"), Expr.ZERO);
        }
        d.finish();
        linker.pop();
        return name;
    }

    /**
     * {@code { "Variants": [ { "Asset": "Piranha", "Scale": 1.5, "Weight": 5 }, ... ], "Scale": 1, "Roll": -90 }}: one body
     * picked by weight at each spawn (a school of different fish), each with its own scale on top of {@code Scale}.
     */
    private void variants(BsonDocument model)
    {
        linker.push("Model");
        Doc d = new Doc(model, linker);
        b.scale = linker.expr(d.formula("Scale"), Expr.ONE);
        b.roll = linker.expr(d.formula("Roll"), Expr.ZERO);
        d.raw("Hitbox");
        BsonValue rows = d.raw("Variants");
        List<String> assets = new ArrayList<>();
        List<Float> scales = new ArrayList<>(), weights = new ArrayList<>();
        if (rows == null || !rows.isArray()) linker.error("Variants is a list of { Asset, Scale, Weight }");
        else
        {
            for (BsonValue row : rows.asArray())
            {
                BsonDocument r = row.isDocument() ? row.asDocument() : null;
                BsonValue a = r != null ? r.get("Asset") : null;
                if (a == null || !a.isString())
                {
                    linker.error("a Variant needs an Asset");
                    continue;
                }
                float weight = r.get("Weight") != null && r.get("Weight").isNumber() ? (float) r.get("Weight").asNumber().doubleValue() : 1f;
                if (weight <= 0f) continue;
                assets.add(a.asString().getValue());
                scales.add(r.get("Scale") != null && r.get("Scale").isNumber() ? (float) r.get("Scale").asNumber().doubleValue() : 1f);
                weights.add(weight);
            }
        }
        if (assets.isEmpty()) linker.error("Variants names no body");
        b.modelVariants = assets.toArray(String[]::new);
        b.variantScale = new float[scales.size()];
        b.variantWeight = new float[weights.size()];
        for (int i = 0; i < scales.size(); i++)
        {
            b.variantScale[i] = scales.get(i);
            b.variantWeight[i] = weights.get(i);
        }
        b.model = assets.isEmpty() ? null : assets.get(0);
        d.finish();
        linker.pop();
    }

    private void area(@Nullable BsonDocument area)
    {
        if (area == null) return;
        linker.push("Area");
        Doc a = new Doc(area, linker);
        b.areaRadius = linker.expr(a.formula("Radius"), Expr.of(3f));
        b.areaFilter = linker.optionalExpr(a.formula("Filter"));
        b.areaEnter = linker.hook(a.raw("OnEnter"));
        b.areaLeave = linker.hook(a.raw("OnLeave"));
        a.finish();
        linker.pop();
    }

    /** {@code { "Max": formula, "Rate": formula (per second, negative drains), "StartPaused": false }}. */
    private void pool(@Nullable BsonDocument pool)
    {
        if (pool == null) return;
        linker.push("Pool");
        Doc p = new Doc(pool, linker);
        Formula max = p.formula("Max");
        if (max == null) linker.error("a Pool needs Max");
        b.poolMax = linker.expr(max, Expr.ZERO);
        b.poolRate = linker.expr(p.formula("Rate"), Expr.ZERO);
        b.poolPaused = p.bool("StartPaused", false);
        p.finish();
        linker.pop();
    }

    // ======================== PER STATE ========================
    /** Each state's Motion, Every and On: the top level's, with the state's own merged over them. */
    @SuppressWarnings("unchecked")
    private void perState(BsonDocument states)
    {
        int n = b.states.length;
        b.onEnterState = new Hook[n];
        b.onExitState = new Hook[n];
        b.everyInterval = new Expr[n][];
        b.everyHook = new Hook[n][];
        b.on = new Int2ObjectMap[n];
        CompiledEntity.Motion[] motion = new CompiledEntity.Motion[n];
        boolean anyMotion = false;

        BsonValue topMotion = asset.motion();
        for (int s = 0; s < n; s++)
        {
            String name = b.states[s];
            BsonValue raw = states.get(name);
            BsonDocument state = raw != null && raw.isDocument() ? raw.asDocument() : new BsonDocument();
            if (raw != null && !raw.isDocument() && !raw.isNull()) linker.error("state '" + name + "' must be an object");
            linker.push("States." + name);
            Doc d = new Doc(state, linker);
            b.onEnterState[s] = hook("OnEnter", d.raw("OnEnter"));
            b.onExitState[s] = hook("OnExit", d.raw("OnExit"));

            BsonValue m = d.has("Motion") ? d.raw("Motion") : topMotion;
            if (m != null)
            {
                motion[s] = motionSpec(m);
                anyMotion = true;
            }
            else motion[s] = still();

            BsonDocument every = merged(asset.every(), d.doc("Every"));
            List<Expr> intervals = new ArrayList<>();
            List<Hook> hooks = new ArrayList<>();
            for (Map.Entry<String, BsonValue> e : every.entrySet())
            {
                if (e.getKey().startsWith("$")) continue;
                if (e.getValue().isNull()) continue;
                linker.push("Every." + e.getKey());
                Expr interval = linker.expr(e.getKey(), Expr.ONE);
                if (interval.isConst() && interval.constValue() <= 0f) linker.error("an Every interval must be positive");
                intervals.add(interval);
                hooks.add(linker.hook(e.getValue()));
                linker.pop();
            }
            b.everyInterval[s] = intervals.toArray(Expr[]::new);
            b.everyHook[s] = hooks.toArray(Hook[]::new);

            BsonDocument on = merged(asset.on(), d.doc("On"));
            Int2ObjectOpenHashMap<Hook> events = new Int2ObjectOpenHashMap<>();
            for (Map.Entry<String, BsonValue> e : on.entrySet())
            {
                if (e.getKey().startsWith("$")) continue;
                if (!e.getValue().isNull()) events.put(Symbols.intern(e.getKey()), hook("On." + e.getKey(), e.getValue()));
            }
            b.on[s] = events;
            d.finish();
            linker.pop();
        }
        b.motionByState = anyMotion ? motion : null;
    }

    private static BsonDocument merged(BsonDocument top, @Nullable BsonDocument state) {
        return state == null ? top : MergeDoc.merge(top, state);
    }

    /** Extension components: each key names a registered part. */
    private void components(BsonDocument components)
    {
        List<AbilityExtensions.PartAttach> extra = new ArrayList<>();
        for (Map.Entry<String, BsonValue> e : components.entrySet())
        {
            if (e.getKey().startsWith("$")) continue;
            if (e.getValue().isNull()) continue;
            AbilityExtensions.PartCompiler pc = Ability7.extensions().part(e.getKey());
            if (pc == null)
            {
                linker.error("Components: no component '" + e.getKey() + "' is registered");
                continue;
            }
            try
            {
                extra.add(pc.compile(e.getValue(), linker));
            }
            catch (RuntimeException ex)
            {
                linker.error("component '" + e.getKey() + "': " + ex.getMessage());
            }
        }
        b.extensionParts = extra.toArray(AbilityExtensions.PartAttach[]::new);
    }

    private static CompiledEntity.Motion still() {
        return new CompiledEntity.Motion(CompiledEntity.MotionKind.STILL, Expr.ZERO, Expr.ZERO, Expr.ZERO, Expr.ZERO, Expr.ZERO, 1f, false,
            null, false, null, Expr.ONE, Expr.ZERO, Expr.of(60f), false, false);
    }

    /**
     * {@code "Still"} or {@code { "Follow": { "Distance": 3 } }}, {@code { "Travel": { "Speed": 22, "Impact": true } }}, {@code { "Drift": {} }},
     * {@code { "Orbit": { "Radius": 1.05, "Height": 1.15, "Period": 7 } }}.
     */
    private CompiledEntity.Motion motionSpec(BsonValue v)
    {
        String kind;
        BsonDocument cfg = null;
        if (v.isString()) kind = v.asString().getValue();
        else if (v.isDocument() && v.asDocument().size() == 1)
        {
            kind = v.asDocument().getFirstKey();
            BsonValue c = v.asDocument().get(kind);
            cfg = c.isDocument() ? c.asDocument() : null;
        }
        else
        {
            linker.error("a motion is \"Still\" or { \"Follow\": { ... } }");
            kind = "Still";
        }
        linker.push("Motion");
        Doc d = new Doc(cfg, linker);
        CompiledEntity.MotionKind k = switch (kind)
        {
            case "Follow" -> CompiledEntity.MotionKind.FOLLOW;
            case "Travel" -> CompiledEntity.MotionKind.TRAVEL;
            case "Drift" -> CompiledEntity.MotionKind.DRIFT;
            case "Coast" -> CompiledEntity.MotionKind.COAST;
            case "Orbit" -> CompiledEntity.MotionKind.ORBIT;
            case "Still" -> CompiledEntity.MotionKind.STILL;
            default ->
            {
                linker.error("unknown motion '" + kind + "'");
                yield CompiledEntity.MotionKind.STILL;
            }
        };
        // Orbit: { Radius, Height, Period }, carried in distance, height and speed.
        boolean orbit = k == CompiledEntity.MotionKind.ORBIT;
        Expr distance = orbit ? linker.expr(d.formula("Radius"), Expr.ONE) : linker.expr(d.formula("Distance"), Expr.of(3f));
        Expr height = linker.expr(d.formula("Height"), Expr.of(orbit ? 1.2f : 1.5f));
        Expr side = linker.expr(d.formula("Side"), Expr.ZERO);
        Expr speed = orbit ? linker.expr(d.formula("Period"), Expr.of(6f))
            : linker.expr(d.formula("Speed"), Expr.of(k == CompiledEntity.MotionKind.DRIFT ? 1f : 20f));
        Expr gravity = linker.expr(d.formula("Gravity"), Expr.ZERO);
        Formula snap = d.formula("Snap");
        boolean impact = d.bool("Impact", false);
        // Follow: Rate caps the approach (blocks/s), Station starts it at its place. Travel: Toward Crosshair
        // aims it at what the owner looks at within Range. Coast: Scale, MinSpeed, MaxSpeed, Compass.
        Expr rate = linker.optionalExpr(d.formula("Rate"));
        boolean station = d.bool("Station", false);
        String toward = d.str("Toward");
        if (toward != null && !toward.equals("Crosshair") && !toward.equals("Look")) linker.error("Toward is Crosshair (what the owner looks at) or Look (its look, the default)");
        Expr range = "Crosshair".equals(toward) ? linker.expr(d.formula("Range"), Expr.of(64f)) : null;
        Expr scale = linker.expr(d.formula("Scale"), Expr.ONE);
        Expr minSpeed = linker.expr(d.formula("MinSpeed"), Expr.ZERO);
        Expr maxSpeed = linker.expr(d.formula("MaxSpeed"), Expr.of(60f));
        boolean compass = "Compass".equals(d.str("Heading"));
        // Orbit: Around Latched circles what a Latch op pinned it to (a bitten body) instead of the owner.
        String around = orbit ? d.str("Around") : null;
        if (around != null && !around.equals("Owner") && !around.equals("Latched")) linker.error("Around is Owner (the default) or Latched");
        d.finish();
        linker.pop();
        return new CompiledEntity.Motion(k, distance, height, side, speed, gravity, snap != null && snap.isLiteral() ? snap.literal() : 0.35f, impact,
            rate, station, range, scale, minSpeed, maxSpeed, compass, "Latched".equals(around));
    }
}
