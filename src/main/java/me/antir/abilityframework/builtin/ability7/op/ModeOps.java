package me.antir.abilityframework.builtin.ability7.op;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.map.MapCodec;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.compile.ModeTable;
import me.antir.abilityframework.builtin.ability7.compile.VarTable;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.Formula;
import me.antir.abilityframework.builtin.ability7.expr.Node;
import me.antir.abilityframework.builtin.ability7.expr.Symbol;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import me.antir.abilityframework.builtin.ability7.runtime.ModeDisplay;
import me.antir.abilityframework.builtin.ability7.runtime.Op;
import me.antir.abilityframework.builtin.ability7.runtime.Presentation;

import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.Map;

/** Ops for an ability's modes ({@code Mode}, {@code Toggle}) and for filling a meter ({@code Progress}). */
public final class ModeOps
{
    private ModeOps() {}

    // ======================== Mode ========================
    /**
     * {@code { "Mode": "Next" }}, {@code "Prev"} or a mode's name: changes which mode is chosen. Next and
     * Prev skip modes whose {@code Requires} is false (still locked by level); a mode that is merely
     * closed ({@code Open} false) can be chosen, and the fallback stands in until it opens. The new
     * mode's name is shown unless {@code "Announce": false} (with a note when it is closed and another runs in its
     * place); {@code "Chat": true} also writes it in chat.
     */
    public static final class ModeSpec implements OpSpec
    {
        public static final BuilderCodec<ModeSpec> CODEC = BuilderCodec.builder(ModeSpec.class, ModeSpec::new)
            .append(new KeyedCodec<>("To", Codec.STRING), (s, v) -> s.to = v, s -> s.to).add()
            .append(new KeyedCodec<>("Announce", Codec.BOOLEAN), (s, v) -> s.announce = v, s -> s.announce).add()
            .append(new KeyedCodec<>("Chat", Codec.BOOLEAN), (s, v) -> s.chat = v, s -> s.chat).add()
            .build();

        String to;
        Boolean announce, chat;

        @Override
        public Op link(Linker l)
        {
            ModeTable table = l.modes();
            if (table == null)
            {
                l.error("this ability declares no Modes");
                return ctx -> true;
            }
            int step = 0, fixed = -1;
            if ("Next".equals(to)) step = 1;
            else if ("Prev".equals(to)) step = -1;
            else
            {
                fixed = to != null ? table.modeIndex(to) : -1;
                if (fixed < 0) l.error("Mode is Next, Prev or a mode's name; '" + to + "' is none of them");
            }
            int dir = step, target = fixed;
            boolean show = !Boolean.FALSE.equals(announce), inChat = Boolean.TRUE.equals(chat);
            return ctx ->
            {
                float[] vars = abilityVars(ctx);
                if (vars == null || table.modeVar < 0 || table.modeVar >= vars.length) return true;
                int n = table.names.length;
                int current = Math.floorMod(Math.round(vars[table.modeVar]), n);
                int next = target;
                for (int k = 1; next < 0 && k <= n; k++)
                {
                    int c = Math.floorMod(current + dir * k, n);
                    Expr req = table.requires(c);
                    if (req == null || req.test(ctx)) next = c;
                }
                if (next < 0) return false;
                choose(ctx, table, next, show, inChat);
                return true;
            };
        }
    }

    /**
     * Makes {@code mode} the chosen one in a cast frame of the ability that owns {@code table}, telling
     * the caster as the {@code Mode} op does. Does not test {@code Requires}; the caller decides that.
     */
    public static void choose(EffectContext ctx, ModeTable table, int mode, boolean show, boolean inChat)
    {
        float[] vars = abilityVars(ctx);
        if (vars == null || table.modeVar < 0 || table.modeVar >= vars.length || mode < 0 || mode >= table.names.length) return;
        write(ctx, vars, table.modeVar, mode);
        boolean closed = !table.inForce[mode].test(ctx);
        if (show) Presentation.notify(ctx.access, ctx.caster, table.display[mode], closed ? ModeDisplay.CLOSED : table.detail[mode]);
        if (inChat) Presentation.chat(ctx.access, ctx.caster, ctx.ability.id, table.display[mode], closed ? ModeDisplay.CLOSED : null);
    }

    // ======================== Toggle ========================
    /**
     * {@code { "Toggle": "Poison" }} flips a toggle; {@code { "Toggle": { "Id": "Poison", "On": true } }}
     * sets it. Turning one on whose {@code Requires} is false is refused (the block ends). {@code Chat} as on Mode.
     */
    public static final class ToggleSpec implements OpSpec
    {
        public static final BuilderCodec<ToggleSpec> CODEC = BuilderCodec.builder(ToggleSpec.class, ToggleSpec::new)
            .append(new KeyedCodec<>("Id", Codec.STRING), (s, v) -> s.id = v, s -> s.id).add()
            .append(new KeyedCodec<>("On", Codec.BOOLEAN), (s, v) -> s.on = v, s -> s.on).add()
            .append(new KeyedCodec<>("Announce", Codec.BOOLEAN), (s, v) -> s.announce = v, s -> s.announce).add()
            .append(new KeyedCodec<>("Chat", Codec.BOOLEAN), (s, v) -> s.chat = v, s -> s.chat).add()
            .build();

        String id;
        Boolean on, announce, chat;

        @Override
        public Op link(Linker l)
        {
            ModeTable table = l.modes();
            int t = table != null && id != null ? table.toggleIndex(id) : -1;
            if (table == null) l.error("this ability declares no Modes");
            else if (t < 0) l.error("unknown toggle '" + id + "'");
            if (t < 0) return ctx -> true;
            Boolean set = on;
            boolean show = !Boolean.FALSE.equals(announce), inChat = Boolean.TRUE.equals(chat);
            return ctx -> toggle(ctx, table, t, set, show, inChat);
        }
    }

    /**
     * Sets toggle {@code t} ({@code set} null flips it) in a cast frame of the ability that owns
     * {@code table}, telling the caster as the {@code Toggle} op does.
     *
     * @return false when turning it on was refused (its {@code Requires} is false)
     */
    public static boolean toggle(EffectContext ctx, ModeTable table, int t, @Nullable Boolean set, boolean show, boolean inChat)
    {
        float[] vars = abilityVars(ctx);
        int slot = table.toggleVar[t];
        if (vars == null || slot < 0 || slot >= vars.length) return true;
        boolean lit = set != null ? set : vars[slot] == 0f;
        Expr req = table.toggleRequires[t];
        if (lit && req != null && !req.test(ctx)) return false;
        write(ctx, vars, slot, lit ? 1f : 0f);
        String state = lit ? ModeDisplay.ON : ModeDisplay.OFF;
        if (show) Presentation.notify(ctx.access, ctx.caster, table.toggleDisplay[t], state);
        if (inChat) Presentation.chat(ctx.access, ctx.caster, ctx.ability.id, table.toggleDisplay[t], state);
        return true;
    }

    // ======================== Progress ========================
    /**
     * {@code { "Progress": { "Var": "Cure", "Add": "0.125 * Power", "Cost": { "CursedEnergy": 45 } } }}
     * fills a var toward its {@code Max} (1 when it has none). Not full yet: the block ends here. Full:
     * the {@code Cost} is paid, the var goes back to its initial value and the block carries on, so
     * what follows is the completion. A cost it cannot pay leaves the meter full and ends the block;
     * the next run tries again. Give the var a {@code Decay} for effort that fades when left alone.
     */
    public static final class ProgressSpec implements OpSpec
    {
        public static final BuilderCodec<ProgressSpec> CODEC = BuilderCodec.builder(ProgressSpec.class, ProgressSpec::new)
            .append(new KeyedCodec<>("Var", Codec.STRING), (s, v) -> s.var = v, s -> s.var).add()
            .append(new KeyedCodec<>("Add", Formula.CODEC), (s, v) -> s.add = v, s -> s.add).add()
            .append(new KeyedCodec<>("Cost", new MapCodec<>(Formula.CODEC, LinkedHashMap::new, false)), (s, v) -> s.cost = v, s -> s.cost).add()
            .build();

        String var;
        Formula add;
        Map<String, Formula> cost;

        @Override
        public Op link(Linker l)
        {
            int slot = -1;
            Node node = var != null ? l.scope().resolve(var, Symbol.S_SELF) : null;
            if (node instanceof Node.Sym sym && sym.symbol().kind() == Symbol.K_VAR) slot = sym.symbol().index();
            else l.error("Progress needs Var, a var declared on this ability or entity");
            if (add == null) l.error("Progress needs Add (how much one run fills)");
            Expr amount = l.expr(add);
            Op pay = null;
            if (cost != null && !cost.isEmpty())
            {
                GuardOps.CostSpec spec = new GuardOps.CostSpec();
                spec.stats = cost;
                spec.otherwise = "Skip";
                pay = spec.link(l);
            }
            int s = slot;
            Op finish = pay;
            return ctx ->
            {
                float[] v = ctx.vars;
                if (s < 0 || s >= v.length) return false;
                VarTable table = table(ctx);
                float full = table != null && table.max[s] < Float.MAX_VALUE ? table.max[s] : 1f;
                write(ctx, v, s, v[s] + amount.eval(ctx));
                if (v[s] < full - 1e-5f) return false;
                if (finish != null && !finish.run(ctx)) return false;
                write(ctx, v, s, table != null ? table.initial[s] : 0f);
                return true;
            };
        }
    }

    // ======================== helpers ========================
    /** The running ability instance's vars (a cast frame only), else null. */
    private static float[] abilityVars(EffectContext ctx) {
        return ctx.owned == null && ctx.instance != null && ctx.ability != null && ctx.ability.modes != null ? ctx.vars : null;
    }

    private static VarTable table(EffectContext ctx) {
        return ctx.owned != null ? (ctx.entity != null ? ctx.entity.vars : null) : (ctx.ability != null ? ctx.ability.vars : null);
    }

    /** A clamped var write that restarts its decay clock and lets the binder recheck any When reading it. */
    private static void write(EffectContext ctx, float[] vars, int slot, float value)
    {
        VarTable table = table(ctx);
        vars[slot] = table != null ? table.clamp(slot, value) : value;
        if (ctx.owned == null && ctx.instance != null)
        {
            long[] touched = ctx.instance.varTouched;
            if (slot < touched.length) touched[slot] = ctx.now;
            ctx.instance.wakeUpkeep();
            if (ctx.set != null) ctx.set.markDirty(AbilitySet.DIRTY_BIND);
        }
    }
}
