package me.antir.abilityframework.builtin.ability.data.constructEntity;

import com.hypixel.hytale.logger.HytaleLogger;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import me.antir.abilityframework.builtin.ability.data.actions.ActionList;
import me.antir.abilityframework.builtin.ability.data.program.AbilityCompiler;
import me.antir.abilityframework.builtin.ability.data.program.AbilityStates;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.asset.ConstructAsset;
import me.antir.abilityframework.builtin.ability.data.asset.Names;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.constructEntity.area.AreaCompiler;
import me.antir.abilityframework.builtin.ability.data.constructEntity.area.AreaDefinition;
import me.antir.abilityframework.builtin.ability.data.constructEntity.area.AreaDefs;
import me.antir.abilityframework.builtin.ability.data.constructEntity.reservoir.ReservoirCompiler;
import me.antir.abilityframework.builtin.ability.data.constructEntity.reservoir.ReservoirDefinition;
import me.antir.abilityframework.builtin.ability.data.constructEntity.reservoir.ReservoirDefs;
import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.StructureCompiler;
import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.StructureDefinition;
import me.antir.abilityframework.builtin.ability.data.constructEntity.structure.StructureDefs;
import me.antir.abilityframework.builtin.ability.data.registry.ConstructEntityRegistry;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.builtin.ability.data.values.terms.ConstructParamTerm;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Compiles a construct document into a {@link ConstructEntityDefinition} at load, through the ordinary
 * {@link AbilityCompiler}: construct behaviour is ability instructions running on a non-player entity.
 *
 * <ul>
 * <li>Params are stamped by the spawner, so {@code @Radius} in behaviour compiles (via the param scope)
 *     to a read of the stamped block on the entity.</li>
 * <li>Param defaults compile outside that scope: they resolve in the spawner's context and must not
 *     read the construct's own params.</li>
 * <li>Anything run outside the construct's own {@code Do} program (lifetime, pulse, area/structure/
 *     reservoir, states, pulse rows, OnBuilt, OnEnd) compiles detached, so {@code @Param} reads the
 *     stamped block live instead of claiming a cast-scratch slot on a frozen builder.</li>
 * </ul>
 */
public final class ConstructEntityCompiler
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    private ConstructEntityCompiler() {}

    /** Compiles every asset and publishes the result; returns the definition count. */
    public static int compileAll(Collection<ConstructAsset> assets)
    {
        List<ConstructEntityDefinition> compiled = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        int failed = 0;

        for (ConstructAsset asset : assets)
        {
            if (asset == null || asset.getId() == null || asset.getId().isEmpty() || asset.isAbstract()) continue;

            errors.clear();
            ConstructEntityDefinition def = compile(asset, errors);
            if (!errors.isEmpty())
            {
                failed++;
                for (String error : errors)
                    LOGGER.atWarning().log("construct '%s': %s", asset.getId(), error);
            }
            if (def != null) compiled.add(def);
        }

        ConstructEntityRegistry.install(compiled);

        // Published here because they compile in the construct's param scope. Live domes re-resolve
        // through the defs by index, so a hot reload reaches domes already standing.
        List<AreaDefinition> areas = new ArrayList<>();
        List<StructureDefinition> structures = new ArrayList<>();
        List<ReservoirDefinition> reservoirs = new ArrayList<>();
        for (ConstructEntityDefinition def : compiled)
        {
            if (def.area() != null) areas.add(def.area());
            if (def.structure() != null) structures.add(def.structure());
            if (def.reservoir() != null) reservoirs.add(def.reservoir());
        }
        AreaDefs.install(areas);
        StructureDefs.install(structures);
        ReservoirDefs.install(reservoirs);

        LOGGER.atInfo().log("ability: compiled %d constructs (%d had errors, %d with areas, %d with structures)",
            compiled.size(), failed, areas.size(), structures.size());
        return compiled.size();
    }

    /** Compiles one asset, or null when it declares nothing that could be spawned. */
    @Nullable
    public static ConstructEntityDefinition compile(ConstructAsset asset, List<String> errors)
    {
        // Names resolve before anything reads a key.
        BsonDocument body = Names.resolve(asset.getBody(), errors);
        String id = asset.getId();

        // The "Construct/" prefix is load-bearing: minted term names are qualified by owner id in one
        // namespace shared with abilities, and a construct named like its ability (every domain) would
        // otherwise have its terms silently overwritten.
        AbilityCompiler out = AbilityCompiler.forOwner("Construct/" + id, asset.getMaxLevel(), errors);

        BsonDocument authoredParams = Bson.doc(body, "Params");
        List<String> paramNames = new ArrayList<>();
        List<Value> paramDefaults = new ArrayList<>();

        // Defaults: outside the param scope and detached, resolved in the spawner's execution.
        out.beginDetached();
        try
        {
            readParams(authoredParams, paramNames, paramDefaults, out);
        }
        finally
        {
            out.endDetached();
        }

        // State names before anything scoped to one compiles.
        BsonDocument authoredStates = Bson.doc(body, "States");
        List<String> stateNames = AbilityStates.readNames(authoredStates, out);

        out.pushParams("construct #" + id, scope(id, paramNames, paramDefaults));
        try
        {
            // Resolved at spawn against the freshly stamped params.
            out.beginDetached();
            Value lifetime;
            Value pulse;
            try
            {
                lifetime = Bson.has(body, "Lifetime")
                    ? out.value(Bson.get(body, "Lifetime"), "Lifetime", 0.0f) : null;
                pulse = Bson.has(body, "Pulse")
                    ? out.value(Bson.get(body, "Pulse"), "Pulse", 0.0f) : null;
            }
            finally
            {
                out.endDetached();
            }

            AreaDefinition area = null;
            StructureDefinition structure = null;
            ReservoirDefinition reservoir = null;
            if (Bson.has(body, "Area") || Bson.has(body, "Structure") || Bson.has(body, "Reservoir"))
            {
                out.beginDetached();
                try
                {
                    if (Bson.has(body, "Area"))
                        area = AreaCompiler.compile("Construct/" + id, Bson.get(body, "Area"), out);
                    if (Bson.has(body, "Structure"))
                        structure = StructureCompiler.compile("Construct/" + id, Bson.get(body, "Structure"), out);
                    if (Bson.has(body, "Reservoir"))
                        reservoir = ReservoirCompiler.compile("Construct/" + id, Bson.get(body, "Reservoir"), out);
                }
                finally
                {
                    out.endDetached();
                }
            }

            ConstructEntityBody shape = ConstructEntityBody.compile(Bson.get(body, "Body"), out);
            byte onOwnerEnd = OwnerEnd.parse(Bson.str(body, "OnOwnerEnd", null));

            // A full program: it runs on the construct's own entity, so it may park.
            Program onSpawn = out.program(Bson.get(body, "Do"), "Do");

            // A block: a repeating pulse must not park.
            ActionList onPulse = out.blockOf(Bson.get(body, "OnPulse"), "OnPulse");

            // Detached: transitions, pulse rows and end handlers run in someone else's execution
            // (Program.EMPTY). Attached, a "@Param" would claim a slot on onSpawn's already-frozen
            // builder and read off the end of an empty array.
            out.beginDetached();
            AbilityStates states;
            ActionList[] statePulse;
            ConstructPulse[] pulses;
            ActionList onBuilt;
            EndHandler[] onEnd;
            try
            {
                states = AbilityStates.compile(authoredStates, stateNames, out);
                statePulse = readStatePulses(authoredStates, stateNames, out);
                pulses = readPulses(Bson.get(body, "Pulses"), stateNames, out);
                onBuilt = out.blockOf(Bson.get(body, "OnBuilt"), "OnBuilt");
                onEnd = EndHandler.compileAll(Bson.get(body, "OnEnd"), out);
            }
            finally
            {
                out.endDetached();
            }

            if (onSpawn.isEmpty() && onPulse.isEmpty() && pulses.length == 0 && onEnd.length == 0
                && onBuilt.isEmpty()
                && !states.isDeclared() && lifetime == null && area == null && structure == null)
            {
                errors.add("declares nothing to do and no lifetime; it would sit in the world forever");
            }

            if (!onBuilt.isEmpty() && structure == null)
            {
                // OnBuilt fires when the structure finishes writing; the usual cause here is a
                // Structure that failed to compile, which firing anyway would hide.
                errors.add("OnBuilt: this construct declares no Structure, so nothing ever finishes"
                    + " building and the hook can never fire — use Do for what should happen at spawn");
            }

            return new ConstructEntityDefinition(id, ConstructEntityRegistry.intern(id),
                paramNames.toArray(new String[0]), paramDefaults.toArray(new Value[0]),
                lifetime, pulse, onOwnerEnd, states, onSpawn, onPulse, statePulse, pulses, onBuilt, onEnd,
                shape, area, structure, reservoir, Carry.compile(Bson.get(body, "Carry"), out));
        }
        finally
        {
            out.popParams();
        }
    }

    /** Reads the params in declaration order; the order is the slot a stamped block is indexed by. */
    private static void readParams(@Nullable BsonDocument authored, List<String> names,
                                   List<Value> defaults, AbilityCompiler out)
    {
        if (authored == null) return;

        out.push("Params");
        try
        {
            for (Map.Entry<String, BsonValue> param : authored.entrySet())
            {
                if (Bson.isComment(param.getKey())) continue;

                names.add(param.getKey());
                defaults.add(out.value(param.getValue(), param.getKey(), 0.0f));
            }
        }
        finally
        {
            out.pop();
        }
    }

    /** Binds each param name to a term that reads its slot off whichever construct is running. */
    private static Object2IntMap<String> scope(String id, List<String> names, List<Value> defaults)
    {
        Object2IntMap<String> scope = new Object2IntOpenHashMap<>();
        scope.defaultReturnValue(-1);

        for (int i = 0; i < names.size(); i++)
        {
            // Fallback for a saved construct whose stamped block is shorter than the definition.
            float fallback = defaults.get(i).isBaked() ? defaults.get(i).bakedAt(1) : 0.0f;
            scope.put(names.get(i),
                AbilityVocabulary.registerTerm(id + "#construct@" + names.get(i),
                    new ConstructParamTerm(i, fallback)));
        }
        return scope;
    }

    /** The independently-timed {@code Pulses} rows. Must be called inside the detached scope. */
    private static ConstructPulse[] readPulses(@Nullable BsonValue authored, List<String> stateNames,
                                               AbilityCompiler out)
    {
        BsonDocument rows = Bson.asDoc(authored);
        if (rows == null || rows.isEmpty()) return ConstructPulse.EMPTY_ARRAY;

        List<ConstructPulse> compiled = new ArrayList<>();
        for (String id : rows.keySet())
        {
            if (Bson.isComment(id)) continue;

            BsonDocument config = Bson.asDoc(Bson.get(rows, id));
            if (config == null)
            {
                out.error("Pulses." + id, "expects an object with an Interval and a Do");
                continue;
            }

            if (!Bson.has(config, "Interval"))
            {
                out.error("Pulses." + id + ".Interval", "a pulse row needs a rate to beat at — the"
                    + " whole point of a row is that it keeps its own");
                continue;
            }

            ActionList actions = out.blockOf(Bson.get(config, "Do"), "Pulses." + id + ".Do");
            if (actions.isEmpty())
            {
                out.error("Pulses." + id + ".Do", "a pulse row with no body would beat forever doing"
                    + " nothing");
                continue;
            }

            // "SureHit": true marks the row and starts it on. The object form always marks, and
            // {"Default": false} leaves it off until something turns it on.
            BsonDocument sureHit = Bson.asDoc(Bson.get(config, "SureHit"));
            compiled.add(new ConstructPulse(id,
                out.value(Bson.get(config, "Interval"), "Pulses." + id + ".Interval", 1.0f),
                actions, stateMask(config, stateNames, id, out),
                sureHit != null || Bson.bool(config, "SureHit", false),
                sureHit == null || Bson.bool(sureHit, "Default", true)));
        }
        return compiled.toArray(new ConstructPulse[0]);
    }

    /** A row's {@code State} list as a bitmask, or 0 for "every state". Unknown names are errors. */
    private static long stateMask(BsonDocument config, List<String> stateNames, String id,
                                  AbilityCompiler out)
    {
        List<String> named = Bson.strings(config, "State");
        if (named.isEmpty()) return 0L;

        long mask = 0L;
        for (String name : named)
        {
            int index = stateNames.indexOf(name);
            if (index < 0)
            {
                out.error("Pulses." + id + ".State", "'" + name + "' is not one of this construct's"
                    + " states " + stateNames);
                continue;
            }
            if (index >= 64)
            {
                out.error("Pulses." + id + ".State", "a construct may not scope a pulse past its"
                    + " 64th state");
                continue;
            }
            mask |= 1L << index;
        }
        // If every name failed, this is 0 and the row runs in every state.
        return mask;
    }

    /** Each state's {@code OnPulse}, run in addition to (not instead of) the shared one. */
    private static ActionList[] readStatePulses(@Nullable BsonDocument authored, List<String> stateNames,
                                                AbilityCompiler out)
    {
        ActionList[] pulses = new ActionList[stateNames.size()];
        java.util.Arrays.fill(pulses, ActionList.EMPTY);
        if (authored == null) return pulses;

        out.push("States");
        try
        {
            for (int i = 0; i < stateNames.size(); i++)
            {
                BsonDocument config = Bson.doc(authored, stateNames.get(i));
                if (!Bson.has(config, "OnPulse")) continue;

                out.push(stateNames.get(i));
                try
                {
                    pulses[i] = out.blockOf(Bson.get(config, "OnPulse"), "OnPulse");
                }
                finally
                {
                    out.pop();
                }
            }
        }
        finally
        {
            out.pop();
        }
        return pulses;
    }
}
