package me.antir.abilityframework.builtin.ability7.compile;

import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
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
import me.antir.abilityframework.builtin.ability7.runtime.Hook;
import me.antir.abilityframework.builtin.ability7.runtime.Op;
import org.bson.BsonDocument;
import org.bson.BsonInt32;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * {@code "Modes"} to a {@link ModeTable}. Three passes, because each needs what the one before made:
 * the hidden vars must exist before the var table is read, the in-force conditions before any op can
 * name a mode, and the tasks last (a task may switch modes itself).
 *
 * <pre>
 * "Modes": {
 *   "Healing": {
 *     "Display": { "Name": "Healing", "Description": "Reverse what was done to your body" }, "Effect": "A7_Reverse_Healing",
 *     "Tasks": { "Health": { "Every": "Fast", "Run": [ ... ] } },
 *     "Toggles": { "Poison": { "Requires": "Level >= 3", "Open": "Tier < 2", "Default": false, "Tasks": { ... } } } },
 *   "Technique": { "Requires": "Level >= 4", "Open": "Tier < 2", "Params": { "Rate": "0.6 + 0.4 * Level" }, "Tasks": { ... } } }
 * </pre>
 * The first mode is the fallback. A mode or toggle may declare its own {@code Params} (local names, like
 * a move's), so a modifier adding a toggle brings its numbers with it. Its {@link Display} icon defaults
 * to its {@code Effect}'s status icon, so the wheel and the status bar show the same picture.
 */
final class ModeCompiler
{
    static final String MODE_VAR = "#Mode";

    @FunctionalInterface
    interface ParamAdder
    {
        /** Adds a param under {@code slot}, read as {@code local} in its own scope; @return its slot */
        int add(String slot, String local, BsonValue value, Scope scope);
    }

    private final Linker linker;
    private final List<String> modeNames = new ArrayList<>();
    private final List<BsonDocument> modeDocs = new ArrayList<>();
    private final List<String> toggleNames = new ArrayList<>();
    private final List<Integer> toggleParent = new ArrayList<>();
    private final List<BsonDocument> toggleDocs = new ArrayList<>();

    // ---- filled by conditions(), read by tasks() ----
    private Scope[] modeScopes = new Scope[0];
    private Scope[] toggleScopes = new Scope[0];
    private Doc[] modeReaders = new Doc[0];
    private Doc[] toggleReaders = new Doc[0];
    private Node[] inForceNodes = new Node[0];
    private Node[] toggleOnNodes = new Node[0];

    ModeCompiler(Linker linker, BsonDocument modes)
    {
        this.linker = linker;
        for (Map.Entry<String, BsonValue> e : modes.entrySet())
        {
            if (e.getValue().isNull() || e.getKey().startsWith("$")) continue;
            if (!e.getValue().isDocument())
            {
                linker.error("mode '" + e.getKey() + "' must be an object");
                continue;
            }
            int mode = modeNames.size();
            modeNames.add(e.getKey());
            BsonDocument doc = e.getValue().asDocument();
            modeDocs.add(doc);
            BsonValue toggles = doc.get("Toggles");
            if (toggles == null || !toggles.isDocument()) continue;
            for (Map.Entry<String, BsonValue> t : toggles.asDocument().entrySet())
            {
                if (t.getValue().isNull() || t.getKey().startsWith("$")) continue;
                if (!t.getValue().isDocument())
                {
                    linker.error("toggle '" + t.getKey() + "' must be an object");
                    continue;
                }
                if (toggleNames.contains(t.getKey()))
                {
                    linker.error("toggle '" + t.getKey() + "' is declared under two modes; toggle names are the ability's own");
                    continue;
                }
                toggleNames.add(t.getKey());
                toggleParent.add(mode);
                toggleDocs.add(t.getValue().asDocument());
            }
        }
    }

    boolean isEmpty() {
        return modeNames.isEmpty();
    }

    static String toggleVar(String toggle) {
        return "#Toggle." + toggle;
    }

    /** Pass 1: the hidden vars (the chosen mode, each toggle's switch) go into the var document. */
    void declareVars(BsonDocument vars)
    {
        if (isEmpty()) return;
        vars.put(MODE_VAR, new BsonInt32(0));
        for (int t = 0; t < toggleNames.size(); t++)
        {
            BsonValue def = toggleDocs.get(t).get("Default");
            boolean on = def != null && def.isBoolean() && def.asBoolean().getValue();
            vars.put(toggleVar(toggleNames.get(t)), new BsonInt32(on ? 1 : 0));
        }
    }

    /**
     * Pass 2: params, names and the in-force conditions. {@code front} is what a condition may read
     * besides the mode's own params (formulas, vars, ability params, built-ins).
     */
    ModeTable conditions(ParamAdder params, Scope paramBase, Scope front, Object2IntMap<String> varSlots)
    {
        int nm = modeNames.size(), nt = toggleNames.size();
        modeScopes = new Scope[nm];
        modeReaders = new Doc[nm];
        String[] display = new String[nm], detail = new String[nm], icon = new String[nm];
        Expr[] requires = new Expr[nm], usable = new Expr[nm];
        int[] effect = new int[nm];
        Node[] ok = new Node[nm];
        for (int i = 0; i < nm; i++)
        {
            String name = modeNames.get(i);
            linker.push("Modes." + name);
            Doc d = new Doc(modeDocs.get(i), linker);
            modeReaders[i] = d;
            modeScopes[i] = localParams(d, name, params, paramBase, Scope.EMPTY);
            effect[i] = effect(d);
            Display shown = Display.read(d, linker).iconFromEffect(effect[i]);
            display[i] = shown.nameOr(name);
            detail[i] = shown.description();
            icon[i] = shown.icon();
            Node req = node(d.formula("Requires"), modeScopes[i].then(front));
            Node open = node(d.formula("Open"), modeScopes[i].then(front));
            if (req != null && req.dep() == DepClass.TARGET) linker.error("Requires cannot read a target");
            requires[i] = req != null ? ExprCompiler.compile(req, "Requires") : null;
            ok[i] = and(req, open);
            usable[i] = ExprCompiler.compile(ok[i], "Usable(" + name + ")");
            linker.pop();
        }

        int modeVar = varSlots.getOrDefault(MODE_VAR, -1);
        Node chosen = new Node.Sym(new Symbol(Symbol.K_VAR, Symbol.S_SELF, modeVar, 0, DepClass.LIVE, MODE_VAR));
        inForceNodes = new Node[nm];
        Node anyOther = null;
        for (int i = 1; i < nm; i++)
        {
            inForceNodes[i] = and(new Node.Binary(Opcode.EQ, chosen, new Node.Num(i)), ok[i]);
            anyOther = anyOther == null ? inForceNodes[i] : new Node.Binary(-Opcode.OR_JNZ, anyOther, inForceNodes[i]);
        }
        // The fallback is in force whenever no other mode is: chosen, or standing in for a closed choice.
        if (nm > 0) inForceNodes[0] = anyOther == null ? new Node.Num(1f) : new Node.Unary(Opcode.NOT, anyOther);

        toggleScopes = new Scope[nt];
        toggleReaders = new Doc[nt];
        String[] tDisplay = new String[nt], tDetail = new String[nt], tIcon = new String[nt];
        int[] tMode = new int[nt], tVar = new int[nt];
        Expr[] tRequires = new Expr[nt], tUsable = new Expr[nt];
        int[] tEffect = new int[nt];
        toggleOnNodes = new Node[nt];
        for (int t = 0; t < nt; t++)
        {
            String name = toggleNames.get(t);
            int mode = toggleParent.get(t);
            linker.push("Modes." + modeNames.get(mode) + ".Toggles." + name);
            Doc d = new Doc(toggleDocs.get(t), linker);
            toggleReaders[t] = d;
            toggleScopes[t] = localParams(d, modeNames.get(mode) + "." + name, params, paramBase, modeScopes[mode]).then(modeScopes[mode]);
            d.raw("Default");
            tEffect[t] = effect(d);
            Display shown = Display.read(d, linker).iconFromEffect(tEffect[t]);
            tDisplay[t] = shown.nameOr(name);
            tDetail[t] = shown.description();
            tIcon[t] = shown.icon();
            Node req = node(d.formula("Requires"), toggleScopes[t].then(front));
            Node open = node(d.formula("Open"), toggleScopes[t].then(front));
            tRequires[t] = req != null ? ExprCompiler.compile(req, "Requires") : null;
            tUsable[t] = ExprCompiler.compile(and(req, open), "Usable(" + name + ")");
            tMode[t] = mode;
            tVar[t] = varSlots.getOrDefault(toggleVar(name), -1);
            Node lit = new Node.Binary(Opcode.NE, new Node.Sym(new Symbol(Symbol.K_VAR, Symbol.S_SELF, tVar[t], 0, DepClass.LIVE, toggleVar(name))), new Node.Num(0f));
            toggleOnNodes[t] = and(and(lit, and(req, open)), inForceNodes[mode]);
            linker.pop();
        }

        Expr[] inForce = new Expr[nm];
        for (int i = 0; i < nm; i++) inForce[i] = ExprCompiler.compile(inForceNodes[i], "Mode(" + modeNames.get(i) + ")");
        Expr[] toggleOn = new Expr[nt];
        for (int t = 0; t < nt; t++) toggleOn[t] = ExprCompiler.compile(toggleOnNodes[t], "Toggle(" + toggleNames.get(t) + ")");
        ModeTable table = new ModeTable(modeNames.toArray(String[]::new), display, detail, requires, modeVar, inForce, effect,
            toggleNames.toArray(String[]::new), tDisplay, tMode, tVar, tRequires, toggleOn, tEffect);
        table.shown(icon, usable, tDetail, tIcon, tUsable);
        return table;
    }

    /** {@code Mode(Healing)} and {@code Toggle(Poison)}: inlined, so they cost what their conditions cost. */
    Scope calls()
    {
        return new Scope()
        {
            @Nullable
            @Override
            public Node resolve(String name, int subject) {
                return null;
            }

            @Nullable
            @Override
            public Node call(String name, String[] args, int subject)
            {
                if (args.length != 1 || subject != Symbol.S_SELF) return null;
                if (name.equals("Mode"))
                {
                    int i = modeNames.indexOf(args[0]);
                    if (i < 0) throw new ExprException("Mode(" + args[0] + "): unknown mode");
                    return inForceNodes[i];
                }
                if (name.equals("Toggle"))
                {
                    int t = toggleNames.indexOf(args[0]);
                    if (t < 0) throw new ExprException("Toggle(" + args[0] + "): unknown toggle");
                    return toggleOnNodes[t];
                }
                return null;
            }
        };
    }

    /** Pass 3: every task, guarded by its mode (or toggle) being in force. */
    void tasks(ModeTable table)
    {
        List<Expr> intervals = new ArrayList<>();
        List<Hook> hooks = new ArrayList<>();
        for (int i = 0; i < modeNames.size(); i++)
        {
            linker.push("Modes." + modeNames.get(i));
            tasks(modeReaders[i].doc("Tasks"), modeScopes[i], table.inForce[i], intervals, hooks);
            modeReaders[i].raw("Toggles");
            modeReaders[i].finish();
            linker.pop();
        }
        for (int t = 0; t < toggleNames.size(); t++)
        {
            linker.push("Modes." + modeNames.get(toggleParent.get(t)) + ".Toggles." + toggleNames.get(t));
            tasks(toggleReaders[t].doc("Tasks"), toggleScopes[t], table.toggleOn[t], intervals, hooks);
            toggleReaders[t].finish();
            linker.pop();
        }
        table.taskIntervals = intervals.toArray(Expr[]::new);
        table.taskHooks = hooks.toArray(Hook[]::new);
    }

    private void tasks(@Nullable BsonDocument doc, Scope local, Expr guard, List<Expr> intervals, List<Hook> hooks)
    {
        if (doc == null) return;
        for (Map.Entry<String, BsonValue> e : doc.entrySet())
        {
            if (e.getValue().isNull() || e.getKey().startsWith("$")) continue;
            linker.push("Tasks." + e.getKey());
            if (!e.getValue().isDocument())
            {
                linker.error("a task is { \"Every\": seconds, \"Run\": [...] }");
                linker.pop();
                continue;
            }
            Doc d = new Doc(e.getValue().asDocument(), linker);
            Formula every = d.formula("Every");
            BsonValue run = d.raw("Run");
            d.finish();
            Expr interval = linker.withScope(local, () -> linker.expr(every, Expr.ONE));
            if (every == null) linker.error("a task needs Every (seconds between runs)");
            else if (interval.isConst() && interval.constValue() <= 0f) linker.error("Every must be positive");
            Hook hook = linker.withScope(local, () -> linker.hook(run));
            intervals.add(interval);
            hooks.add(guarded(hook, guard));
            linker.pop();
        }
    }

    /** The same hook with a check of its mode (or toggle) at the head of every block. */
    private static Hook guarded(Hook hook, Expr guard)
    {
        Op check = ctx -> guard.test(ctx);
        Hook.Block[] blocks = hook.blocks();
        Hook.Block[] out = new Hook.Block[blocks.length];
        for (int b = 0; b < blocks.length; b++)
        {
            Op[] ops = new Op[blocks[b].ops().length + 1];
            ops[0] = check;
            System.arraycopy(blocks[b].ops(), 0, ops, 1, ops.length - 1);
            out[b] = new Hook.Block(blocks[b].name(), ops, blocks[b].reuse());
        }
        return new Hook(out);
    }

    /** A mode's or toggle's {@code Params}: local names over {@code "Owner/Param"} slots, each reading the earlier ones. */
    private Scope localParams(Doc d, String owner, ParamAdder params, Scope paramBase, Scope outer)
    {
        Object2IntOpenHashMap<String> local = new Object2IntOpenHashMap<>();
        local.defaultReturnValue(-1);
        Scope scope = Scopes.slots(local, Symbol.K_PARAM, DepClass.BAKE);
        BsonDocument doc = d.doc("Params");
        if (doc == null) return scope;
        linker.push("Params");
        for (Map.Entry<String, BsonValue> e : doc.entrySet())
        {
            if (e.getKey().startsWith("$")) continue;
            local.put(e.getKey(), params.add(owner + "/" + e.getKey(), e.getKey(), e.getValue(), scope.then(outer).then(paramBase)));
        }
        linker.pop();
        return scope;
    }

    /** {@code "Effect": "A7_Reverse_Healing"}: the native effect shown while it is in force; -1 when absent. */
    private int effect(Doc d)
    {
        String id = d.str("Effect");
        if (id == null) return -1;
        int index = linker.effectIndex(id);
        return index < 0 ? -1 : index;
    }

    @Nullable
    private Node node(@Nullable Formula f, Scope scope)
    {
        if (f == null) return null;
        return linker.withScope(scope, () -> linker.node(f));
    }

    @Nullable
    private static Node and(@Nullable Node a, @Nullable Node b)
    {
        if (a == null) return b != null ? b : new Node.Num(1f);
        if (b == null) return a;
        return new Node.Binary(-Opcode.AND_JZ, a, b);
    }
}
