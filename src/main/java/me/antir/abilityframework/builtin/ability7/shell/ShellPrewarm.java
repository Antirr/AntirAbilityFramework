package me.antir.abilityframework.builtin.ability7.shell;

import com.hypixel.hytale.protocol.InteractionType;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.asset.A7AbilityAsset;
import me.antir.abilityframework.builtin.ability7.compile.CompiledAbility;
import me.antir.abilityframework.builtin.ability7.compile.CompiledMove;
import me.antir.abilityframework.builtin.ability7.compile.Definitions;
import me.antir.abilityframework.builtin.ability7.component.CastState;
import me.antir.abilityframework.builtin.ability7.expr.ExprEnv;
import me.antir.abilityframework.builtin.ability7.runtime.Bake;
import me.antir.abilityframework.builtin.ability7.runtime.Casts;
import me.antir.abilityframework.builtin.ability7.runtime.Decks;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * The startup pass: every chain and key root the content can ask for, made before any world ticks.
 * It walks exactly what the binder will ask for, so a bind finds everything already loaded:
 * per ability, per level (the base, no modifiers), per key, every combination of which conditional
 * moves are offered (a When the binder decides, a combo window) and which of the offered ones are
 * refused (cooling, unaffordable).
 */
final class ShellPrewarm
{
    /** Past this many moves on one key the combinations are left to the binder (made on first use). */
    private static final int MAX_MOVES_PER_KEY = 5;

    private ShellPrewarm() {}

    static void run()
    {
        if (KeyRouting.focusMode()) ShellCompiler.focusRoot(List.of(), 0);
        Definitions defs = Ability7.definitions();
        for (A7AbilityAsset asset : A7AbilityAsset.getAssetMap().getAssetMap().values())
        {
            int index = A7AbilityAsset.getAssetMap().getIndex(asset.getId());
            if (index < 0 || index == Integer.MIN_VALUE) continue;
            CompiledAbility ab = defs.ability(index, new int[0]);
            if (ab == null) continue;
            Map<InteractionType, List<CompiledMove>> byKey = keys(ab);
            for (int level = 1; level <= ab.maxLevel; level++)
            {
                float[] params = Bake.paramsAt(ab, level);
                ExprEnv env = Bake.envAt(params, level);
                float slow = Bake.chargeSlowScale(ab, params);
                for (List<CompiledMove> moves : byKey.values())
                {
                    if (moves.size() > MAX_MOVES_PER_KEY) continue;
                    roots(ab, moves, env, slow);
                }
            }
        }
    }

    /** The moves each key can offer, most specific first (file order breaks ties), double taps left out. */
    static Map<InteractionType, List<CompiledMove>> keys(CompiledAbility ab)
    {
        Map<InteractionType, List<CompiledMove>> out = new EnumMap<>(InteractionType.class);
        for (CompiledMove m : ab.moves)
        {
            if (m.input != null && m.taps <= 1) out.computeIfAbsent(m.input, k -> new ArrayList<>()).add(m);
        }
        for (List<CompiledMove> l : out.values()) l.sort((a, b) -> Integer.compare(b.specificity(), a.specificity()));
        return out;
    }

    private static void roots(CompiledAbility ab, List<CompiledMove> all, ExprEnv env, float slow)
    {
        // What a fresh instance offers: moves that start disabled are switched on at runtime, if ever.
        List<CompiledMove> moves = new ArrayList<>(all);
        moves.removeIf(m -> !m.enabledByDefault);
        if (moves.isEmpty()) return;
        String[] bodies = new String[moves.size()];
        for (int i = 0; i < bodies.length; i++) bodies[i] = ShellCompiler.body(moves.get(i), env, slow, null);
        boolean tap = hasDoubleTap(ab, moves.get(0).input);
        // Under FocusKeys a slot key runs these behind its focus step, so that root is made too.
        boolean slotKey = KeyRouting.focusMode() && KeyRouting.onSlotKey(moves.get(0));

        List<Integer> conditional = new ArrayList<>();
        for (int i = 0; i < moves.size(); i++)
        {
            if (offeredSometimes(moves.get(i))) conditional.add(i);
        }
        for (int offerMask = 0; offerMask < 1 << conditional.size(); offerMask++)
        {
            List<Integer> offered = new ArrayList<>();
            for (int i = 0; i < moves.size(); i++)
            {
                int c = conditional.indexOf(i);
                if (c < 0 || (offerMask & 1 << c) != 0) offered.add(i);
            }
            if (offered.isEmpty()) continue;
            List<Integer> refusable = new ArrayList<>();
            for (int p = 0; p < offered.size(); p++)
            {
                if (refusable(moves.get(offered.get(p)))) refusable.add(p);
            }
            for (int refusedMask = 0; refusedMask < 1 << refusable.size(); refusedMask++)
            {
                List<ShellCompiler.Entry> entries = new ArrayList<>();
                List<CompiledMove> entryMoves = new ArrayList<>();
                for (int p = 0; p < offered.size(); p++)
                {
                    int r = refusable.indexOf(p);
                    boolean refused = r >= 0 && (refusedMask & 1 << r) != 0;
                    CompiledMove m = moves.get(offered.get(p));
                    entries.add(entry(m, p, refused, tap, bodies[offered.get(p)]));
                    entryMoves.add(m);
                }
                ShellCompiler.keyRoot(entries);
                if (slotKey) focusRoots(ab, entryMoves, entries, env, slow);
            }
        }
    }

    /**
     * The slot key roots for one candidate list: held before the charge when {@code first} commits (its bodies remade with
     * that lead), and pressed at once too when its {@code SlotHold} is decided at bind (Pull Orb with an orb in hand).
     */
    private static void focusRoots(CompiledAbility ab, List<CompiledMove> moves, List<ShellCompiler.Entry> entries, ExprEnv env, float slow)
    {
        CompiledMove first = moves.get(0);
        boolean decided = first.slotHold.isConst();
        int hold = KeyRouting.focusable(ab) && (!decided || first.slotHold.constValue() != 0f)
            ? ShellCompiler.slotHoldTicks(first, env, Decks.charges(null, null, first), true) : 0;
        if (hold == 0 || !decided) ShellCompiler.focusRoot(entries, 0);
        if (hold == 0) return;
        List<ShellCompiler.Entry> held = new ArrayList<>(entries.size());
        for (int i = 0; i < entries.size(); i++)
        {
            ShellCompiler.Entry e = entries.get(i);
            String body = e.body() != null ? ShellCompiler.body(moves.get(i), env, slow, null, hold) : null;
            held.add(new ShellCompiler.Entry(e.kind(), body, e.index(), e.movement(), e.movementValue(), e.server(), e.settles(), e.parallel()));
        }
        ShellCompiler.focusRoot(held, hold);
    }

    /** A move the binder sometimes leaves off its key: a When it decides itself, or a combo window. */
    static boolean offeredSometimes(CompiledMove m)
    {
        if (m.comboAfter >= 0) return true;
        for (int t : m.whenTiers)
        {
            if (t == 1) return true;
        }
        return false;
    }

    /** A move that can be refused at the press: it has a cooldown, a charge pool or a cost. */
    static boolean refusable(CompiledMove m) {
        return !(m.cooldown.isConst() && m.cooldown.constValue() <= 0f) || m.charges > 0 || m.costStats.length > 0;
    }

    static boolean hasDoubleTap(CompiledAbility ab, InteractionType key)
    {
        for (CompiledMove m : ab.moves)
        {
            if (m.taps > 1 && m.input == key) return true;
        }
        return false;
    }

    /** The root entry for one offered candidate: refused (silent, or counting presses for a double tap) or its gate. */
    static ShellCompiler.Entry entry(CompiledMove m, int index, boolean refused, boolean tap, String body)
    {
        if (refused) return new ShellCompiler.Entry(tap ? ShellCompiler.EntryKind.TAP : ShellCompiler.EntryKind.DENIED, null, index,
            new int[0], new boolean[0], false, false, m.lane == CastState.LANE_PARALLEL);
        int predicted = 0;
        boolean server = false;
        for (int t : m.whenTiers)
        {
            if (t == 0) predicted++;
            server |= t == 2;
        }
        int[] movement = new int[predicted];
        boolean[] values = new boolean[predicted];
        for (int a = 0, p = 0; a < m.whenTiers.length; a++)
        {
            if (m.whenTiers[a] != 0) continue;
            movement[p] = m.whenMovement[a];
            values[p++] = m.whenMovementValue[a];
        }
        return new ShellCompiler.Entry(ShellCompiler.EntryKind.GATE, body, index, movement, values, server, Casts.settles(m), m.lane == CastState.LANE_PARALLEL);
    }
}
