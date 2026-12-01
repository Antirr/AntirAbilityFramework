package me.antir.abilityframework.builtin.ability7.compile;

import com.hypixel.hytale.codec.EmptyExtraInfo;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.InteractionCameraSettings;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.asset.A7AbilityAsset;
import me.antir.abilityframework.builtin.ability7.asset.AppendList;
import me.antir.abilityframework.builtin.ability7.asset.A7EntityAsset;
import me.antir.abilityframework.builtin.ability7.asset.MergeDoc;
import me.antir.abilityframework.builtin.ability7.asset.A7ModifierAsset;
import me.antir.abilityframework.builtin.ability7.component.CastState;
import me.antir.abilityframework.builtin.ability7.core.Symbols;
import me.antir.abilityframework.builtin.ability7.core.progression.ProgressNotices;
import me.antir.abilityframework.builtin.ability7.core.progression.Requirement;
import me.antir.abilityframework.builtin.ability7.core.progression.Requirements;
import me.antir.abilityframework.builtin.ability7.core.progression.XpKinds;
import me.antir.abilityframework.builtin.ability7.expr.Builtins;
import me.antir.abilityframework.builtin.ability7.expr.DepClass;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.ExprCompiler;
import me.antir.abilityframework.builtin.ability7.expr.ExprException;
import me.antir.abilityframework.builtin.ability7.expr.Formula;
import me.antir.abilityframework.builtin.ability7.expr.Node;
import me.antir.abilityframework.builtin.ability7.expr.Opcode;
import me.antir.abilityframework.builtin.ability7.expr.Scope;
import me.antir.abilityframework.builtin.ability7.expr.Scopes;
import me.antir.abilityframework.builtin.ability7.expr.Symbol;
import me.antir.abilityframework.builtin.ability7.runtime.EndReason;
import me.antir.abilityframework.builtin.ability7.runtime.Hook;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Ability asset (plus its structural modifiers) to {@link CompiledAbility}. The structural patch is a
 * {@link MergeDoc#merge} over {@code Moves}, so a modifier injects a block, a stage or a whole move
 * with the same rules a {@code Parent} uses.
 */
final class AbilityCompiler
{
    private final Definitions defs;
    private final A7AbilityAsset asset;
    private final int index;
    private final List<A7ModifierAsset> mods;
    private final long key;
    private final List<String> errors;

    private final Object2IntOpenHashMap<String> paramSlots = new Object2IntOpenHashMap<>();
    private final List<String> paramNames = new ArrayList<>();
    private final List<Expr> paramBase = new ArrayList<>();
    private final Object2IntOpenHashMap<String> varSlots = new Object2IntOpenHashMap<>();
    private final Object2IntOpenHashMap<String> refSlots = new Object2IntOpenHashMap<>();
    private final Object2IntOpenHashMap<String> bankSlots = new Object2IntOpenHashMap<>();
    private Linker linker;
    private long tagBase;
    @Nullable
    private ModeTable modes;
    private boolean modesRun;

    AbilityCompiler(Definitions defs, A7AbilityAsset asset, int index, List<A7ModifierAsset> mods, long key, List<String> errors)
    {
        this.defs = defs;
        this.asset = asset;
        this.index = index;
        this.mods = mods;
        this.key = key;
        this.errors = errors;
        paramSlots.defaultReturnValue(-1);
        varSlots.defaultReturnValue(-1);
        refSlots.defaultReturnValue(-1);
        bankSlots.defaultReturnValue(-1);
    }

    CompiledAbility compile()
    {
        String id = asset.getId();
        Builtins builtins = defs.builtins();
        Scope abilityParams = Scopes.slots(paramSlots, Symbol.K_PARAM, DepClass.BAKE);
        linker = new Linker("Ability " + id, abilityParams.then(builtins), errors, refSlots);
        linker.bankSlots(bankSlots);

        // ---- structure ----
        String[] labels = asset.labels();
        BsonDocument moves = asset.moves();
        BsonDocument modeDoc = asset.modes();
        Int2IntOpenHashMap swaps = new Int2IntOpenHashMap();
        for (A7ModifierAsset m : mods)
        {
            labels = AppendList.join(labels, m.labelsAdd());
            if (m.moves() != null) moves = MergeDoc.merge(moves, m.moves());
            if (m.modes() != null) modeDoc = MergeDoc.merge(modeDoc, m.modes());
            for (Map.Entry<String, BsonValue> e : m.swap().entrySet())
            {
                int from = A7EntityAsset.getAssetMap().getIndex(e.getKey());
                int to = e.getValue().isString() ? A7EntityAsset.getAssetMap().getIndex(e.getValue().asString().getValue()) : -1;
                if (from < 0 || to < 0 || from == Integer.MIN_VALUE || to == Integer.MIN_VALUE)
                    linker.error("modifier " + m.getId() + " swaps unknown entities " + e.getKey() + " -> " + e.getValue());
                else swaps.put(from, to);
            }
        }
        long labelMask = Symbols.labelMask(labels);
        tagBase = labelMask;

        // ---- params: each may read the ones declared before it ----
        linker.push("Params");
        for (Map.Entry<String, BsonValue> e : asset.params().entrySet())
        {
            if (!e.getKey().startsWith("$")) addParam(e.getKey(), e.getKey(), e.getValue(), abilityParams.then(builtins));
        }
        if (paramSlots.getInt("ChargeSlowScale") < 0) addParamValue("ChargeSlowScale", Expr.ONE);
        linker.pop();

        // ---- vars (plus the hidden ones modes keep their choice in) ----
        ModeCompiler modeCompiler = new ModeCompiler(linker, modeDoc);
        BsonDocument varDoc = asset.vars().clone();
        for (String name : varDoc.keySet())
        {
            if (name.startsWith("#")) linker.error("var '" + name + "': names starting with # are the framework's");
        }
        modeCompiler.declareVars(varDoc);
        linker.push("Vars");
        VarTable vars = VarTable.read(varDoc, linker, varSlots);
        linker.pop();
        Scope varScope = Scopes.slots(varSlots, Symbol.K_VAR, DepClass.LIVE);

        // ---- formulas: live named expressions, inlined where used; each may read the ones before it ----
        Map<String, Node> formulaNodes = new LinkedHashMap<>();
        Scope formulas = Scopes.nodes(formulaNodes);
        linker.push("Formulas");
        for (Map.Entry<String, BsonValue> e : asset.formulas().entrySet())
        {
            String name = e.getKey();
            if (name.startsWith("$") || e.getValue().isNull()) continue;
            if (Builtins.isReserved(name)) linker.error("formula '" + name + "' shadows a built-in");
            if (paramSlots.getInt(name) >= 0 || varSlots.getInt(name) >= 0) linker.error("formula '" + name + "' has the name of a param or var");
            linker.push(name);
            try
            {
                Formula f = Formula.from(e.getValue());
                Node n = linker.withScope(formulas.then(varScope), () -> linker.node(f));
                if (n != null) formulaNodes.put(name, n);
            }
            catch (ExprException ex)
            {
                linker.error(ex.getMessage());
            }
            linker.pop();
        }
        linker.pop();

        // ---- modes: conditions first (ops may name a mode), then their tasks ----
        Scope extra = formulas.then(varScope);
        if (!modeCompiler.isEmpty())
        {
            modes = modeCompiler.conditions(this::modeParam, abilityParams.then(builtins), extra, varSlots);
            linker.modes(modes);
            extra = modeCompiler.calls().then(extra);
            Scope taskScope = extra;
            linker.withScope(taskScope, () ->
            {
                modeCompiler.tasks(modes);
                return null;
            });
        }
        Scope moveExtra = extra;

        // ---- moves: built in two passes so a Combo can name a move declared after it ----
        List<CompiledMove.Builder> built = new ArrayList<>();
        List<String> comboNames = new ArrayList<>();
        for (Map.Entry<String, BsonValue> e : moves.entrySet())
        {
            if (e.getValue().isNull()) continue;
            if (!e.getValue().isDocument())
            {
                linker.error("move '" + e.getKey() + "' must be an object");
                continue;
            }
            if (built.size() >= 64)
            {
                linker.error("more than 64 moves");
                break;
            }
            linker.push("Moves." + e.getKey());
            String[] combo = new String[1];
            CompiledMove.Builder b = move(built.size(), e.getKey(), template(e.getValue().asDocument()), abilityParams, moveExtra, builtins, combo);
            linker.pop();
            built.add(b);
            comboNames.add(combo[0]);
        }
        // Moves of one CooldownGroup share the first one's row (its cooldown, pool and charges).
        Map<String, Integer> rows = new java.util.HashMap<>();
        for (CompiledMove.Builder b : built)
        {
            if (b.cooldownGroup == null) continue;
            Integer lead = rows.putIfAbsent(b.cooldownGroup, b.index);
            if (lead == null) continue;
            b.cooldownRow = lead;
            if ((b.charges > 0) != (built.get(lead).charges > 0))
                linker.error("moves " + built.get(lead).name + " and " + b.name + " share CooldownGroup " + b.cooldownGroup + " but only one has Charges");
        }
        CompiledMove[] compiled = new CompiledMove[built.size()];
        for (int i = 0; i < compiled.length; i++)
        {
            CompiledMove.Builder b = built.get(i);
            String after = comboNames.get(i);
            if (after != null)
            {
                for (CompiledMove.Builder o : built)
                {
                    if (o.name.equals(after)) b.comboAfter = o.index;
                }
                if (b.comboAfter < 0) linker.error("move " + b.name + ": Combo.After names unknown move '" + after + "'");
                else if (b.comboAfter == b.index) linker.error("move " + b.name + " cannot follow itself");
            }
            compiled[i] = b.build();
        }
        checkSpecificity(compiled);
        // Modes with no Tasks are a stored choice (a stance a host reads, a wheel picks): nothing has to run them.
        if (modes != null && modes.taskCount() > 0 && !modesRun && !asset.decksPerMode())
            linker.error("Modes declare Tasks but no move runs them (\"Active\": { \"Modes\": true })");

        // ---- press patterns across the moves ----
        CompiledMove.Specials specials = specials(asset.specials());
        if (specials != null && Arrays.stream(compiled).noneMatch(m -> m.token != Tokens.NONE))
            linker.error("Specials are press patterns, and no move leaves a Token");
        if (asset.decksPerMode() && modes == null) linker.error("DecksPerMode keeps decks per mode, and the ability declares no Modes");

        // ---- progression and unlock: their hooks see vars and formulas, like a move's ----
        CompiledProgression progression = progression(moveExtra);
        CompiledUnlock unlock = unlock();
        Hook onFocus = focusHook(moveExtra, "OnEnter");
        Hook onUnfocus = focusHook(moveExtra, "OnLeave");

        CompiledAbility compiledAbility = new CompiledAbility(index, id, labels, labelMask, asset.maxLevel(), Symbols.intern(asset.group()),
            paramSlots, paramNames.toArray(String[]::new), paramBase.toArray(Expr[]::new),
            varSlots, vars, compiled, refSlots, swaps, key, modes, bankSlots.size(), progression, unlock, specials, asset.decksPerMode());
        compiledAbility.innate = asset.innate();
        compiledAbility.onFocus = onFocus;
        compiledAbility.onUnfocus = onUnfocus;
        return compiledAbility;
    }

    // ======================== FOCUS ========================
    /** {@code Focus: { OnEnter, OnLeave }}, one of the two: seen with vars and formulas, as a move's hooks are. */
    private Hook focusHook(Scope extra, String key)
    {
        BsonDocument block = asset.focus();
        if (block == null) return Hook.EMPTY;
        linker.push("Focus");
        try
        {
            Doc d = new Doc(block, linker);
            BsonValue raw = d.raw(key);
            Hook hook = raw == null ? Hook.EMPTY : linker.withScope(extra, () -> linker.hook(raw));
            // Each pass reads one of the two; the other is not a typo.
            d.raw(key.equals("OnEnter") ? "OnLeave" : "OnEnter");
            d.finish();
            return hook;
        }
        finally
        {
            linker.pop();
        }
    }

    // ======================== PROGRESSION ========================
    private CompiledProgression progression(Scope extra)
    {
        linker.push("Progression");
        Doc d = new Doc(asset.progression(), linker);

        Formula curve = d.formula("XpToNext");
        Expr xpToNext = curve != null ? linker.withScope(extra, () -> linker.expr(curve, null)) : null;
        if (xpToNext == null) xpToNext = linker.expr(Ability7.config().progression().xpToNext(), Expr.of(100f));
        if (!xpToNext.dep().atMost(DepClass.BAKE)) linker.error("XpToNext must be known at bake (Level, params, Config)");

        Expr[] taps = new Expr[XpKinds.COUNT];
        List<CompiledProgression.Share> shares = new ArrayList<>();
        BsonDocument experience = d.doc("Experience");
        if (experience != null)
        {
            linker.push("Experience");
            for (Map.Entry<String, BsonValue> e : experience.entrySet())
            {
                if (e.getKey().startsWith("$") || e.getValue().isNull()) continue;
                if (e.getKey().equals("Shares"))
                {
                    shares(e.getValue(), extra, shares);
                    continue;
                }
                int kind = XpKinds.of(e.getKey());
                if (kind < 0)
                {
                    linker.error("unknown experience moment '" + e.getKey() + "' (" + XpKinds.names() + ")");
                    continue;
                }
                try
                {
                    Formula f = Formula.from(e.getValue());
                    taps[kind] = linker.withScope(Scopes.HIT.then(extra), () -> linker.expr(f, null));
                }
                catch (ExprException ex)
                {
                    linker.error(e.getKey() + ": " + ex.getMessage());
                }
            }
            linker.pop();
        }

        Hook onLevelUp = progressionHook(d, "OnLevelUp", extra);
        Hook onLearned = progressionHook(d, "OnLearned", extra);

        int notifyXp = ProgressNotices.DEFAULT, notifyLevelUp = ProgressNotices.DEFAULT, notifyLearned = ProgressNotices.DEFAULT;
        BsonValue notify = d.raw("Notify");
        if (notify != null)
        {
            linker.push("Notify");
            if (notify.isDocument())
            {
                Doc n = new Doc(notify.asDocument(), linker);
                notifyXp = ProgressNotices.channels(n.raw("Experience"), linker);
                notifyLevelUp = ProgressNotices.channels(n.raw("LevelUp"), linker);
                notifyLearned = ProgressNotices.channels(n.raw("Learned"), linker);
                n.finish();
            }
            else notifyXp = notifyLevelUp = notifyLearned = ProgressNotices.channels(notify, linker);
            linker.pop();
        }
        d.finish();
        linker.pop();
        return new CompiledProgression(xpToNext, taps, onLevelUp, onLearned, notifyXp, notifyLevelUp, notifyLearned)
            .withShares(shares.toArray(CompiledProgression.Share[]::new));
    }

    /** {@code [ { "On": "Dealt", "Amount": "Hit.Amount * 0.5", "To": "Limitless" } ]} */
    private void shares(BsonValue v, Scope extra, List<CompiledProgression.Share> out)
    {
        linker.push("Shares");
        if (!v.isArray()) linker.error("Shares is a list of { On, Amount, To }");
        else for (int i = 0; i < v.asArray().size(); i++)
        {
            BsonValue s = v.asArray().get(i);
            linker.push(Integer.toString(i));
            if (!s.isDocument()) linker.error("a share is { On, Amount, To }");
            else
            {
                Doc sd = new Doc(s.asDocument(), linker);
                String on = sd.str("On"), to = sd.str("To");
                int kind = "LevelUp".equals(on) ? CompiledProgression.Share.LEVEL_UP : on != null ? XpKinds.of(on) : -1;
                if (kind == -1) linker.error("On is LevelUp or one of " + XpKinds.names());
                if (to == null || to.isEmpty()) linker.error("a share needs To (an ability id or a host's track)");
                Formula amount = sd.formula("Amount");
                Expr a = amount != null ? linker.withScope(Scopes.HIT.then(extra), () -> linker.expr(amount, Expr.ZERO)) : Expr.ZERO;
                sd.finish();
                if (kind != -1 && to != null) out.add(new CompiledProgression.Share(kind, a, to));
            }
            linker.pop();
        }
        linker.pop();
    }

    private Hook progressionHook(Doc d, String key, Scope extra)
    {
        BsonValue raw = d.raw(key);
        if (raw == null) return Hook.EMPTY;
        linker.push(key);
        try
        {
            return linker.withScope(extra, () -> linker.hook(raw));
        }
        finally
        {
            linker.pop();
        }
    }

    @Nullable
    private CompiledUnlock unlock()
    {
        BsonDocument block = asset.unlock();
        if (block == null) return null;
        linker.push("Unlock");
        Doc d = new Doc(block, linker);
        linker.push("Requires");
        Requirement[] requires = Requirements.list(d.raw("Requires"), linker);
        linker.pop();
        String trigger = d.str("Trigger");
        BsonValue chanceValue = d.raw("Chance");
        float chance = 1f;
        if (chanceValue != null)
        {
            if (!chanceValue.isNumber()) linker.error("Chance must be a number from 0 to 1");
            else chance = (float) chanceValue.asNumber().doubleValue();
            if (trigger == null) linker.error("Chance is rolled when a Trigger fires; without a Trigger it does nothing");
        }
        int level = Math.max(1, d.integer("Level", 1));
        boolean equip = d.bool("Equip", false);
        String message = d.str("Message");
        if (requires.length == 0 && trigger == null) linker.error("an Unlock with no Requires and no Trigger would teach the ability to every player at once");
        d.finish();
        linker.pop();
        return new CompiledUnlock(requires, trigger, Math.max(0f, Math.min(1f, chance)), level, equip, message);
    }

    /** A mode's or toggle's own param, under {@code "Mode/Param"} like a move's. */
    private int modeParam(String slot, String local, BsonValue value, Scope scope)
    {
        addParam(slot, local, value, scope);
        return paramSlots.getInt(slot);
    }

    /** {@code "Template": "Other_Ability/Move"} — the template move's document under this one. */
    private BsonDocument template(BsonDocument doc)
    {
        BsonValue t = doc.get("Template");
        if (t == null || !t.isString()) return doc;
        String ref = t.asString().getValue();
        int slash = ref.indexOf('/');
        String abilityId = slash < 0 ? ref : ref.substring(0, slash);
        A7AbilityAsset other = A7AbilityAsset.getAssetMap().getAsset(abilityId);
        if (other == null)
        {
            linker.error("template ability '" + abilityId + "' not found");
            return doc;
        }
        BsonDocument tm;
        if (slash < 0)
        {
            BsonDocument all = other.moves();
            tm = all.isEmpty() ? null : all.values().iterator().next().asDocument();
        }
        else
        {
            BsonValue v = other.moves().get(ref.substring(slash + 1));
            tm = v != null && v.isDocument() ? v.asDocument() : null;
        }
        if (tm == null)
        {
            linker.error("template '" + ref + "' not found");
            return doc;
        }
        BsonDocument merged = MergeDoc.merge(template(tm), doc);
        merged.remove("Template");
        return merged;
    }

    private void addParam(String slotName, String localName, BsonValue value, Scope scope)
    {
        if (Builtins.isReserved(localName)) linker.error("param '" + localName + "' shadows a built-in");
        Expr e;
        try
        {
            e = ExprCompiler.compile(Formula.from(value).parse(scope), Formula.from(value).toString());
        }
        catch (ExprException ex)
        {
            // An ability param that is a string but no formula is TEXT ("ChargeClip": "Indra"), the
            // bundle rule: substituted by name into op fields, so a base can name a clip its children set.
            if (value.isString() && slotName.equals(localName))
            {
                linker.textParam(localName, value);
                return;
            }
            linker.error("param '" + localName + "': " + ex.getMessage());
            e = Expr.ZERO;
        }
        if (!e.dep().atMost(DepClass.BAKE)) linker.error("param '" + localName + "' reads a cast-time value; params bake per level");
        addParamValue(slotName, e);
    }

    private void addParamValue(String slotName, Expr e)
    {
        paramSlots.put(slotName, paramNames.size());
        paramNames.add(slotName);
        paramBase.add(e);
    }

    // ======================== MOVES ========================
    private CompiledMove.Builder move(int moveIndex, String name, BsonDocument doc, Scope abilityParams, Scope vars, Builtins builtins, String[] comboOut)
    {
        Doc d = new Doc(doc, linker);
        d.raw("Template");
        CompiledMove.Builder b = new CompiledMove.Builder();
        b.index = moveIndex;
        b.name = name;

        // Move params: local names over "Move/Param" slots; each may read earlier ones and the ability's.
        Object2IntOpenHashMap<String> local = new Object2IntOpenHashMap<>();
        local.defaultReturnValue(-1);
        Scope moveParams = Scopes.slots(local, Symbol.K_PARAM, DepClass.BAKE);
        BsonDocument params = d.doc("Params");
        if (params != null)
        {
            linker.push("Params");
            for (Map.Entry<String, BsonValue> e : params.entrySet())
            {
                if (e.getKey().startsWith("$")) continue;
                String slot = name + "/" + e.getKey();
                addParam(slot, e.getKey(), e.getValue(), moveParams.then(abilityParams).then(builtins));
                local.put(e.getKey(), paramSlots.getInt(slot));
            }
            linker.pop();
        }
        Scope scope = moveParams.then(abilityParams).then(vars).then(builtins);
        return linker.withScope(moveParams.then(vars), () -> moveBody(b, d, scope, comboOut));
    }

    private CompiledMove.Builder moveBody(CompiledMove.Builder b, Doc d, Scope scope, String[] comboOut)
    {
        String input = d.str("Input");
        if ("Crouch".equals(input)) b.gesture = CompiledMove.GESTURE_CROUCH;
        else if (input != null && !input.equals("None"))
        {
            try
            {
                b.input = InteractionType.valueOf(input);
            }
            catch (IllegalArgumentException e)
            {
                linker.error("unknown Input '" + input + "'");
            }
        }
        b.lane = d.bool("Parallel", false) ? CastState.LANE_PARALLEL : CastState.LANE_MAIN;
        b.enabledByDefault = d.bool("Enabled", true);
        b.steerOnRelease = d.bool("SteerOnRelease", false);
        b.slotHold = linker.expr(d.formula("SlotHold"), Expr.of(1f));
        when(b, d.str("When"), scope);

        BsonDocument combo = d.doc("Combo");
        if (combo != null)
        {
            linker.push("Combo");
            Doc c = new Doc(combo, linker);
            comboOut[0] = c.str("After");
            if (comboOut[0] == null) linker.error("Combo needs After (the move this one follows)");
            b.comboWithin = linker.expr(c.formula("Within"), Expr.of(0.6f));
            c.finish();
            linker.pop();
        }

        List<Expr> everyIntervals = new ArrayList<>();
        List<Hook> everyHooks = new ArrayList<>();
        List<Integer> everyPhases = new ArrayList<>();
        every(d.doc("Every"), CompiledMove.PHASE_CHARGE | CompiledMove.PHASE_ACTIVE, everyIntervals, everyHooks, everyPhases);
        StringBuilder style = new StringBuilder();

        // ---- charge ----
        BsonDocument charge = d.doc("Charge");
        if (charge != null)
        {
            linker.push("Charge");
            Doc c = new Doc(charge, linker);
            float[] mouse = mouse(c.raw("MouseSensitivity"), new float[] { 1f, 0.25f });
            b.chargeAnimation = anim("Animation", c.raw("Animation"));
            b.holdAnimation = anim("HoldAnimation", c.raw("HoldAnimation"));
            b.announce = c.bool("Announce", false);
            b.chargeHud = c.bool("Hud", true);
            b.chargeOptional = c.bool("Optional", false);
            b.holdToken = token(c.str("Token"), "Charge.Token");
            InteractionCameraSettings camera = camera(c.raw("Camera"), null);
            b.stages = stages(c.doc("Stages"), mouse, camera);
            b.hang = c.bool("Hang", true);
            b.minStages = linker.expr(c.formula("MinStages"), Expr.ZERO);
            if (!b.minStages.dep().atMost(DepClass.BAKE)) linker.error("MinStages must be known at bake (Level, params, Config)");
            b.startStage = linker.expr(c.formula("Start"), Expr.ZERO);
            if (b.startStage.dep() == DepClass.TARGET) linker.error("Start cannot read a target");
            String under = c.str("Undercharged");
            if (under != null)
            {
                switch (under)
                {
                    case "Fizzle" -> b.undercharged = CompiledMove.Undercharged.FIZZLE;
                    case "Cancel" -> b.undercharged = CompiledMove.Undercharged.CANCEL;
                    case "Fire" -> b.undercharged = CompiledMove.Undercharged.FIRE;
                    default -> linker.error("Undercharged is Fizzle, Cancel or Fire");
                }
            }
            every(c.doc("Every"), CompiledMove.PHASE_CHARGE, everyIntervals, everyHooks, everyPhases);
            style.append(charge.toJson());
            c.finish();
            linker.pop();
        }

        // ---- cost / cooldown ----
        String payAt = d.str("PayAt");
        if (payAt != null && !payAt.equals("Gate") && !payAt.equals("Activate")) linker.error("PayAt is Gate or Activate");
        b.payAt = "Activate".equals(payAt) ? CompiledMove.PayAt.ACTIVATE : CompiledMove.PayAt.GATE;
        // An entry may be { "Amount": x, "PayAt": "Gate" } to be paid at the press when the rest waits for the
        // release (an ammunition entry fee beside a draw-scaled energy price).
        BsonDocument cost = d.doc("Cost");
        if (cost != null)
        {
            int n = cost.size();
            b.costStats = new int[n];
            b.costAmounts = new Expr[n];
            b.costGate = new boolean[n];
            int i = 0;
            for (Map.Entry<String, BsonValue> e : cost.entrySet())
            {
                // A host resource by name (CompiledMove.resourceCost encodes it below every stat index), else an engine stat.
                int resource = Ability7.extensions().resourceIndex(e.getKey());
                b.costStats[i] = resource >= 0 ? CompiledMove.resourceCost(resource) : linker.statIndex(e.getKey());
                BsonValue v = e.getValue();
                boolean gate = b.payAt == CompiledMove.PayAt.GATE;
                if (v.isDocument())
                {
                    BsonDocument entry = v.asDocument();
                    String at = entry.isString("PayAt") ? entry.getString("PayAt").getValue() : null;
                    if (at != null && !at.equals("Gate") && !at.equals("Activate")) linker.error("Cost." + e.getKey() + ".PayAt is Gate or Activate");
                    if (at != null) gate = at.equals("Gate");
                    v = entry.containsKey("Amount") ? entry.get("Amount") : org.bson.BsonNull.VALUE;
                }
                b.costAmounts[i] = linker.expr(Formula.from(v));
                b.costGate[i] = gate;
                i++;
            }
        }
        b.cooldown = linker.expr(d.formula("Cooldown"), Expr.ZERO);
        // A pool's size may grow with the level ("Level", a table): baked per instance, so it must be a bake-time number.
        Formula charges = d.formula("Charges");
        if (charges != null)
        {
            b.chargesExpr = linker.expr(charges, Expr.ZERO);
            if (!b.chargesExpr.dep().atMost(DepClass.BAKE)) linker.error("Charges must be known at bake (Level, params, Config)");
            b.charges = b.chargesExpr.isConst() && b.chargesExpr.constValue() < 1f ? 0 : 1;
            if (b.charges == 0) b.chargesExpr = null;
        }
        b.lockout = linker.optionalExpr(d.formula("Lockout"));
        if (b.lockout != null && b.charges == 0) linker.error("Lockout is how long an emptied pool waits; give the move Charges");
        b.between = linker.optionalExpr(d.formula("Between"));
        b.cooldownGroup = d.str("CooldownGroup");
        String cooldownAt = d.str("CooldownAt");
        if (cooldownAt != null && !cooldownAt.equals("Activate") && !cooldownAt.equals("Manual")) linker.error("CooldownAt is Activate or Manual");
        b.cooldownManual = "Manual".equals(cooldownAt);

        // ---- active / recover ----
        BsonDocument active = d.doc("Active");
        if (active != null)
        {
            linker.push("Active");
            Doc a = new Doc(active, linker);
            b.duration = linker.expr(a.formula("Duration"), Expr.ZERO);
            String until = a.str("Until");
            if (until != null)
            {
                switch (until)
                {
                    case "Time" -> b.until = CompiledMove.Until.TIME;
                    case "Release" -> b.until = CompiledMove.Until.RELEASE;
                    case "Press" -> b.until = CompiledMove.Until.PRESS;
                    default -> linker.error("Until is Time, Release or Press");
                }
            }
            b.activeMoveSpeed = linker.expr(a.formula("MoveSpeed"), Expr.ONE);
            if (!b.activeMoveSpeed.dep().atMost(DepClass.BAKE)) linker.error("Active MoveSpeed must be known at bake");
            every(a.doc("Every"), CompiledMove.PHASE_ACTIVE, everyIntervals, everyHooks, everyPhases);
            if (a.bool("Modes", false))
            {
                if (modes == null) linker.error("Active.Modes runs the ability's Modes, and it declares none");
                else
                {
                    modesRun = true;
                    b.runsModes = true;
                    for (int t = 0; t < modes.taskCount(); t++)
                    {
                        everyIntervals.add(modes.taskIntervals[t]);
                        everyHooks.add(modes.taskHooks[t]);
                        everyPhases.add(CompiledMove.PHASE_ACTIVE);
                    }
                }
            }
            BsonDocument at = a.doc("At");
            if (at != null)
            {
                List<Expr> times = new ArrayList<>();
                List<Hook> hooks = new ArrayList<>();
                for (Map.Entry<String, BsonValue> e : at.entrySet())
                {
                    if (e.getValue().isNull()) continue;
                    linker.push("At." + e.getKey());
                    times.add(linker.expr(e.getKey(), Expr.ZERO));
                    hooks.add(linker.hook(e.getValue()));
                    linker.pop();
                }
                b.atTimes = times.toArray(Expr[]::new);
                b.atHooks = hooks.toArray(Hook[]::new);
            }
            style.append(active.getString("Until", new org.bson.BsonString("Time")).getValue());
            a.finish();
            linker.pop();
        }
        if (b.until == CompiledMove.Until.RELEASE && b.stages.length > 0)
            linker.error("Until: Release holds an uncharged move; a charged move holds with Charge.Hang");
        b.everyIntervals = everyIntervals.toArray(Expr[]::new);
        b.everyHooks = everyHooks.toArray(Hook[]::new);
        b.everyPhases = everyPhases.stream().mapToInt(Integer::intValue).toArray();
        b.recover = linker.expr(d.formula("Recover"), Expr.ZERO);

        // ---- interruption: move, else ability, else config ----
        b.failOnDamage = d.has("FailOnDamage") ? d.bool("FailOnDamage", false)
            : asset.failOnDamage() != null ? asset.failOnDamage() : false;
        b.cancelOnOtherClick = d.has("CancelOnOtherClick") ? d.bool("CancelOnOtherClick", false)
            : asset.cancelOnOtherClick() != null ? asset.cancelOnOtherClick() : Ability7.config().cancelOnOtherClick();
        BsonDocument push = d.doc("Pushback");
        if (push != null)
        {
            linker.push("Pushback");
            Doc p = new Doc(push, linker);
            b.pushback = new CompiledMove.Pushback(literal(p, "MinDelay", 0.1f), literal(p, "MaxDelay", 0.4f), literal(p, "MaxTotal", 1f),
                literal(p, "MinDamage", 0f), literal(p, "MaxDamage", 20f));
            p.finish();
            linker.pop();
        }

        // ---- hooks ----
        b.onStart = hook("OnStart", d.raw("OnStart"));
        b.onActivate = hook("OnActivate", d.raw("OnActivate"));
        b.onSettled = hook("OnSettled", d.raw("OnSettled"));
        BsonDocument onEnd = d.doc("OnEnd");
        if (onEnd != null)
        {
            for (Map.Entry<String, BsonValue> e : onEnd.entrySet())
            {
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

        // ---- end policy ----
        Arrays.fill(b.cooldownOn, Float.NaN);
        reasonFloats(d.doc("Refund"), b.refund, "Refund");
        reasonFloats(d.doc("CooldownOn"), b.cooldownOn, "CooldownOn");
        String[] endOwned = d.strings("EndOwned");
        b.endOwned = new int[endOwned.length];
        for (int i = 0; i < endOwned.length; i++) b.endOwned[i] = Symbols.intern(endOwned[i]);

        // ---- presentation / trust ----
        b.display = Display.read(d, linker);
        String trust = d.str("Trust");
        b.confirm = "Confirm".equals(trust);
        if (trust != null && !trust.equals("Confirm") && !trust.equals("Optimistic")) linker.error("Trust is Optimistic or Confirm");
        b.activateAnimation = anim("Animation", d.raw("Animation"));
        b.fizzleAnimation = anim("FizzleAnimation", d.raw("FizzleAnimation"));
        b.taps = Math.max(1, d.integer("Taps", 1));
        if (b.taps > 2) linker.error("Taps is 1 or 2");
        if (b.taps > 1 && b.input == null && b.gesture == 0) linker.error("Taps needs an Input");
        b.activateSound = d.str("Sound");
        Formula rt = d.formula("RunTime");
        b.activateRunTime = rt != null && rt.isLiteral() ? rt.literal() : 0f;
        b.activateCamera = d.str("CameraEffect");
        b.activateMoveSpeed = Math.max(0f, literal(d, "MoveSpeed", 1f));
        b.chain = chain(d.doc("Chain"));
        b.token = token(d.str("Token"), "Token");
        if (b.chain != null && b.stages.length > 0 && b.undercharged != CompiledMove.Undercharged.FIRE)
            linker.error("a Chain on a charged move plays when the key is let go before the first stage, so it needs Undercharged: Fire");
        if (b.chargeOptional && Arrays.stream(b.stages).noneMatch(s -> s.chain() != null && s.chain().isDeck()))
            linker.error("Charge.Optional needs a stage whose Chain is a Deck (the charge exists while that deck has a card)");
        boolean anyChain = b.chain != null;
        for (CompiledMove.Stage s : b.stages) anyChain |= s.chain() != null;
        if (anyChain && b.until != CompiledMove.Until.TIME) linker.error("a move with a Chain cannot be held or toggled (Active.Until)");
        b.shellStyle = Objects.hash(style.toString(), b.failOnDamage, b.cancelOnOtherClick, b.pushback);

        // ---- interrupt rules ----
        b.tags = tagBase | Symbols.labelMask(d.strings("Labels"));
        b.interrupting = Symbols.exactMask(d.strings("Interrupting"));
        b.interruptedBy = Symbols.exactMask(d.strings("InterruptedBy"));
        b.blocking = Symbols.exactMask(d.strings("Blocking"));
        b.blockedBy = Symbols.exactMask(d.strings("BlockedBy"));

        d.finish();
        return b;
    }

    /** {@code "Every": { "0.5": hook, "Interval * 2": hook }}: the key is the interval formula. */
    private void every(@Nullable BsonDocument doc, int phases, List<Expr> intervals, List<Hook> hooks, List<Integer> phaseOut)
    {
        if (doc == null) return;
        for (Map.Entry<String, BsonValue> e : doc.entrySet())
        {
            if (e.getValue().isNull()) continue;
            linker.push("Every." + e.getKey());
            Expr interval = linker.expr(e.getKey(), Expr.ONE);
            if (interval.isConst() && interval.constValue() <= 0f) linker.error("an Every interval must be positive");
            intervals.add(interval);
            hooks.add(linker.hook(e.getValue()));
            phaseOut.add(phases);
            linker.pop();
        }
    }

    /**
     * {@code "Chain": { "Within": 1.0, "Steps": [ { "Animation", "Sound", "CameraEffect", "RunTime", "MoveSpeed" }, ... ] }}
     * or {@code "Chain": { "Within": 1.0, "Deck": "Light", "Size": 3, "Default": ["Card_A", ...], "Move": "Play" }}:
     * a native weapon string on one release bracket (the move's: before the first stage; a stage's: from it).
     * Steps are literals, since the client plays them; a deck's cards are resolved per player when bound.
     */
    @Nullable
    private CompiledMove.Chain chain(@Nullable BsonDocument doc)
    {
        if (doc == null) return null;
        linker.push("Chain");
        Doc c = new Doc(doc, linker);
        float within = literal(c, "Within", 1f);
        String deck = c.str("Deck");
        BsonValue steps = c.raw("Steps");
        List<CompiledMove.ChainStep> out = new ArrayList<>();
        int size = 0;
        String[] defaults = new String[0];
        String cardMove = "Play";
        String open = null;
        boolean required = false;
        if (deck != null)
        {
            if (steps != null) linker.error("a Chain has Steps or a Deck, not both");
            defaults = c.strings("Default");
            size = c.integer("Size", Math.max(1, defaults.length));
            if (size < 1 || size > 16) linker.error("a deck's Size is 1 to 16");
            if (defaults.length > size) linker.error("Default lists more cards than the deck's Size");
            String move = c.str("Move");
            if (move != null) cardMove = move;
            open = c.str("Open");
            required = c.bool("Required", false);
            if (open != null && varSlots.getInt(open) < 0) linker.error("Open names a var of this ability (how many slots are usable), and '" + open + "' is none");
        }
        else if (steps == null || !steps.isArray() || steps.asArray().isEmpty())
            linker.error("Chain needs Steps (a list of { Animation, Sound, CameraEffect, RunTime, MoveSpeed }) or a Deck");
        else
        {
            for (int i = 0; i < steps.asArray().size(); i++)
            {
                BsonValue v = steps.asArray().get(i);
                linker.push("Steps." + i);
                if (!v.isDocument())
                {
                    linker.error("a chain step is an object");
                    linker.pop();
                    continue;
                }
                Doc s = new Doc(v.asDocument(), linker);
                CompiledMove.Anim anim = anim("Animation", s.raw("Animation"));
                String sound = s.str("Sound");
                String camera = s.str("CameraEffect");
                float runTime = Math.max(0f, literal(s, "RunTime", 0f));
                float speed = Math.max(0f, literal(s, "MoveSpeed", 1f));
                s.finish();
                linker.pop();
                out.add(new CompiledMove.ChainStep(anim, sound, camera, runTime, speed));
            }
        }
        c.finish();
        linker.pop();
        return new CompiledMove.Chain(out.toArray(CompiledMove.ChainStep[]::new), deck, size, defaults, cardMove, within, open, required);
    }

    /**
     * {@code "Specials": { "Size": 6, "Open": "ComboSlots", "Within": 1.2, "MinKeys": 3, "Move": "Play", "Default": [ { "Keys": "L L H", "Card": "X" } ] }}
     * (ability level): press patterns the player fills, spelled in {@link Tokens} (each move's Token, a held release's Charge.Token,
     * P from the Press op, C<n> after special n).
     */
    @Nullable
    private CompiledMove.Specials specials(@Nullable BsonDocument doc)
    {
        if (doc == null) return null;
        linker.push("Specials");
        Doc c = new Doc(doc, linker);
        float within = literal(c, "Within", 1.2f);
        int minKeys = c.integer("MinKeys", 2);
        String open = c.str("Open");
        if (open != null && varSlots.getInt(open) < 0) linker.error("Open names a var of this ability, and '" + open + "' is none");
        String move = c.str("Move");
        BsonValue defaults = c.raw("Default");
        List<CompiledMove.Special> out = new ArrayList<>();
        if (defaults != null && !defaults.isArray()) linker.error("Default is a list of { Keys, Card }");
        else if (defaults != null)
        {
            for (int i = 0; i < defaults.asArray().size(); i++)
            {
                BsonValue v = defaults.asArray().get(i);
                linker.push("Default." + i);
                if (!v.isDocument()) linker.error("a special is { \"Keys\": \"L L H\", \"Card\": \"...\" }");
                else
                {
                    Doc s = new Doc(v.asDocument(), linker);
                    String keys = s.str("Keys");
                    String card = s.str("Card");
                    byte[] parsed = keys != null ? Tokens.parse(keys) : null;
                    if (parsed == null || !Tokens.legal(parsed, minKeys))
                        linker.error("Keys is up to 6 tokens (L, H, L^, H^, LB, HB, P, C0..C5) ending on a press, at least " + minKeys + " unless it follows a special, e.g. \"L L H\"");
                    else if (card == null || card.isEmpty()) linker.error("a special needs a Card");
                    else out.add(new CompiledMove.Special(parsed, card));
                    s.finish();
                }
                linker.pop();
            }
        }
        int size = c.integer("Size", Math.max(1, out.size()));
        if (size < 1 || size > Tokens.MAX_COMBOS) linker.error("Specials Size is 1 to " + Tokens.MAX_COMBOS + " (each special leaves its own C<n> token)");
        if (out.size() > size) linker.error("Default lists more specials than Size");
        c.finish();
        linker.pop();
        return new CompiledMove.Specials(size, open, within, minKeys, move != null ? move : "Play", out.toArray(CompiledMove.Special[]::new));
    }

    /** A Token key: one of {@link Tokens}' names, or NONE when absent. */
    private byte token(@Nullable String name, String key)
    {
        if (name == null) return Tokens.NONE;
        byte t = Tokens.of(name);
        if (t == Tokens.NONE || Tokens.isCombo(t)) linker.error(key + " is one of L, H, L^, H^, LB, HB, P");
        return t;
    }

    private float literal(Doc d, String key, float fallback)
    {
        Formula f = d.formula(key);
        if (f == null) return fallback;
        if (!f.isLiteral()) linker.error(key + " must be a number");
        return f.isLiteral() ? f.literal() : fallback;
    }

    /** {@code "Clip"} or {@code { "Id": "Clip", "Set": "Shield" }} (Set = an item animation set; absent = the model's own). */
    @Nullable
    private CompiledMove.Anim anim(String key, @Nullable BsonValue v)
    {
        if (v == null) return null;
        if (v.isString()) return new CompiledMove.Anim(v.asString().getValue(), null);
        if (v.isDocument() && v.asDocument().isString("Id"))
        {
            BsonDocument d = v.asDocument();
            return new CompiledMove.Anim(d.getString("Id").getValue(), d.isString("Set") ? d.getString("Set").getValue() : null);
        }
        linker.error(key + " is a clip name or { \"Id\": ..., \"Set\": ... }");
        return null;
    }

    /** {@code 0.4} or {@code { "Target": 0.4, "Duration": 0.5 }}; null keeps {@code previous}. */
    private float[] mouse(@Nullable BsonValue v, float[] previous)
    {
        if (v == null) return previous;
        if (v.isNumber()) return new float[] { (float) v.asNumber().doubleValue(), previous[1] };
        if (v.isDocument())
        {
            BsonDocument m = v.asDocument();
            float target = m.isNumber("Target") ? (float) m.getNumber("Target").doubleValue() : previous[0];
            float duration = m.isNumber("Duration") ? (float) m.getNumber("Duration").doubleValue() : previous[1];
            return new float[] { target, duration };
        }
        linker.error("MouseSensitivity is a number or { Target, Duration }");
        return previous;
    }

    /** The engine's own camera block ({@code { "FirstPerson": [...], "ThirdPerson": [...] }}); null keeps {@code previous}. */
    @Nullable
    private InteractionCameraSettings camera(@Nullable BsonValue v, @Nullable InteractionCameraSettings previous)
    {
        if (v == null) return previous;
        if (!v.isDocument())
        {
            linker.error("Camera is an object: { \"FirstPerson\": [...], \"ThirdPerson\": [...] }");
            return previous;
        }
        try
        {
            return InteractionCameraSettings.CODEC.decode(v.asDocument(), EmptyExtraInfo.EMPTY);
        }
        catch (RuntimeException e)
        {
            linker.error("Camera: " + e.getMessage());
            return previous;
        }
    }

    private Hook hook(String name, @Nullable BsonValue v)
    {
        linker.push(name);
        Hook h = linker.hook(v);
        linker.pop();
        return h;
    }

    private void reasonFloats(@Nullable BsonDocument doc, float[] out, String what)
    {
        if (doc == null) return;
        for (Map.Entry<String, BsonValue> e : doc.entrySet())
        {
            if (!e.getValue().isNumber())
            {
                linker.error(what + "." + e.getKey() + " must be a number");
                continue;
            }
            float v = (float) e.getValue().asNumber().doubleValue();
            switch (e.getKey())
            {
                case "Any" -> Arrays.fill(out, v);
                case "Cancel" ->
                {
                    for (EndReason r : EndReason.values())
                    {
                        if (!r.isSuccess()) out[r.ordinal()] = v;
                    }
                }
                case "Success" ->
                {
                    for (EndReason r : EndReason.values())
                    {
                        if (r.isSuccess()) out[r.ordinal()] = v;
                    }
                }
                default ->
                {
                    EndReason r = EndReason.byName(e.getKey());
                    if (r == null) linker.error(what + ": unknown reason '" + e.getKey() + "'");
                    else out[r.ordinal()] = v;
                }
            }
        }
    }

    /** Stages in file order (numeric keys sorted as numbers); each carries the previous stage's speed, mouse and camera unless it sets its own. */
    private CompiledMove.Stage[] stages(@Nullable BsonDocument doc, float[] mouse, @Nullable InteractionCameraSettings camera)
    {
        if (doc == null || doc.isEmpty()) return new CompiledMove.Stage[0];
        List<String> keys = new ArrayList<>(doc.keySet());
        keys.removeIf(k -> doc.get(k).isNull());
        boolean numeric = keys.stream().allMatch(k -> k.matches("\\d+"));
        if (numeric) keys.sort((a, c) -> Integer.compare(Integer.parseInt(a), Integer.parseInt(c)));

        CompiledMove.Stage[] out = new CompiledMove.Stage[keys.size()];
        Expr speed = Expr.ONE;
        for (int i = 0; i < out.length; i++)
        {
            String k = keys.get(i);
            linker.push("Stages." + k);
            BsonValue v = doc.get(k);
            Doc r = new Doc(v.isDocument() ? v.asDocument() : null, linker);
            if (!v.isDocument()) linker.error("a stage is an object");
            Expr time = linker.expr(r.formula("Time"), Expr.of(0.5f));
            if (!time.dep().atMost(DepClass.BAKE)) linker.error("a stage Time must be known at bake (Level, params, Config)");
            if (r.has("MoveSpeed"))
            {
                speed = linker.expr(r.formula("MoveSpeed"), Expr.ONE);
                if (!speed.dep().atMost(DepClass.BAKE)) linker.error("a stage MoveSpeed must be known at bake");
            }
            mouse = mouse(r.raw("MouseSensitivity"), mouse);
            camera = camera(r.raw("Camera"), camera);
            CompiledMove.Anim anim = anim("Animation", r.raw("Animation"));
            String name = r.str("Name");
            Hook onReach = hook("OnReach", r.raw("OnReach"));
            CompiledMove.Chain chain = chain(r.doc("Chain"));
            r.finish();
            linker.pop();
            out[i] = new CompiledMove.Stage(k, name != null ? name : k, time, speed, anim, onReach, mouse[0], mouse[1], camera, chain);
        }
        return out;
    }

    // ======================== WHEN ========================
    private void when(CompiledMove.Builder b, @Nullable String text, Scope scope)
    {
        if (text == null || text.isBlank()) return;
        Node root;
        try
        {
            root = ExprCompiler.parse(text, scope);
        }
        catch (ExprException e)
        {
            linker.error("When: " + e.getMessage());
            return;
        }
        if (root.dep() == DepClass.TARGET) linker.error("When cannot read a target");
        b.when = ExprCompiler.compile(root, text);

        List<Node> atoms = new ArrayList<>();
        split(root, atoms);
        b.whenAtoms = new String[atoms.size()];
        b.whenTiers = new int[atoms.size()];
        b.whenExprs = new Expr[atoms.size()];
        b.whenMovement = new int[atoms.size()];
        b.whenMovementValue = new boolean[atoms.size()];
        for (int i = 0; i < atoms.size(); i++)
        {
            Node a = atoms.get(i);
            b.whenAtoms[i] = render(a);
            b.whenTiers[i] = tier(a);
            b.whenExprs[i] = ExprCompiler.compile(a, b.whenAtoms[i]);
            b.whenMovement[i] = -1;
            if (b.whenTiers[i] == 0)
            {
                boolean negated = a instanceof Node.Unary u && u.op() == Opcode.NOT;
                Node.Sym s = (Node.Sym) (negated ? ((Node.Unary) a).a() : a);
                b.whenMovement[i] = s.symbol().index();
                b.whenMovementValue[i] = !negated;
            }
        }
    }

    private static void split(Node n, List<Node> out)
    {
        if (n instanceof Node.Binary bin && bin.op() == -Opcode.AND_JZ)
        {
            split(bin.a(), out);
            split(bin.b(), out);
        }
        else out.add(n);
    }

    /** 0 predicted, 1 synced, 2 server. */
    static int tier(Node atom)
    {
        Node inner = atom instanceof Node.Unary u && u.op() == Opcode.NOT ? u.a() : atom;
        if (inner instanceof Node.Sym s && s.symbol().kind() == Symbol.K_MOVEMENT && s.symbol().subject() == Symbol.S_SELF)
        {
            int m = s.symbol().index();
            if (m == Symbol.M_SNEAKING || m == Symbol.M_RUNNING || m == Symbol.M_JUMPING || m == Symbol.M_SWIMMING || m == Symbol.M_FLYING || m == Symbol.M_GLIDING)
                return 0;
        }
        return syncedOnly(atom) ? 1 : 2;
    }

    private static boolean syncedOnly(Node n)
    {
        if (n instanceof Node.Sym s)
        {
            int k = s.symbol().kind();
            return k == Symbol.K_PARAM || k == Symbol.K_VAR || k == Symbol.K_LEVEL || k == Symbol.K_LEVEL_OF || k == Symbol.K_CONFIG
                || ((k == Symbol.K_ACTIVE || k == Symbol.K_GROUP_COUNT) && s.symbol().subject() == Symbol.S_SELF)
                || (k >= Symbol.K_TERM_BASE && s.symbol().subject() == Symbol.S_SELF && Ability7.extensions().isSyncedTerm(k));
        }
        if (n instanceof Node.Num) return true;
        if (n instanceof Node.Unary u) return syncedOnly(u.a());
        if (n instanceof Node.Binary bin) return syncedOnly(bin.a()) && syncedOnly(bin.b());
        if (n instanceof Node.Ternary t) return syncedOnly(t.cond()) && syncedOnly(t.a()) && syncedOnly(t.b());
        if (n instanceof Node.Call c) return Arrays.stream(c.args()).allMatch(AbilityCompiler::syncedOnly);
        if (n instanceof Node.Table t) return syncedOnly(t.index());
        if (n instanceof Node.Curve c) return syncedOnly(c.x());
        return false;
    }

    /** Canonical text of a node, so the same atom written two ways compares equal. */
    static String render(Node n)
    {
        if (n instanceof Node.Num num) return Float.toString(num.value());
        if (n instanceof Node.Sym s) return (s.symbol().subject() == Symbol.S_SELF ? "" : Symbol.subjectName(s.symbol().subject()) + ".") + s.symbol().name();
        if (n instanceof Node.Unary u) return (u.op() == Opcode.NOT ? "!" : "-") + render(u.a());
        if (n instanceof Node.Binary b) return "(" + render(b.a()) + " " + b.op() + " " + render(b.b()) + ")";
        if (n instanceof Node.Ternary t) return "(" + render(t.cond()) + "?" + render(t.a()) + ":" + render(t.b()) + ")";
        if (n instanceof Node.Call c)
        {
            StringBuilder sb = new StringBuilder("f").append(c.fn()).append('(');
            for (Node a : c.args()) sb.append(render(a)).append(',');
            return sb.append(')').toString();
        }
        if (n instanceof Node.Table t) return Arrays.toString(t.values()) + "[" + render(t.index()) + "]";
        if (n instanceof Node.Curve c) return "curve(" + render(c.x()) + Arrays.toString(c.points()) + ")";
        return n.toString();
    }

    /**
     * Moves sharing a key are tried most specific first (more conditions first, then file order), so
     * a move states only what it needs. The one thing that cannot be ordered is two moves under the
     * exact same condition.
     */
    private void checkSpecificity(CompiledMove[] moves)
    {
        for (int i = 0; i < moves.length; i++)
        {
            for (int j = i + 1; j < moves.length; j++)
            {
                CompiledMove a = moves[i], c = moves[j];
                if (a.input == null || a.input != c.input || a.comboAfter != c.comboAfter || a.taps != c.taps) continue;
                Set<String> sa = new HashSet<>(Arrays.asList(a.whenAtoms));
                Set<String> sc = new HashSet<>(Arrays.asList(c.whenAtoms));
                if (sa.equals(sc)) linker.error("moves " + a.name + " and " + c.name + " both claim " + a.input + " under the same condition");
            }
        }
    }
}
