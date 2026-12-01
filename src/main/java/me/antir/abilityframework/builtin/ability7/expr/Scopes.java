package me.antir.abilityframework.builtin.ability7.expr;

import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;

import javax.annotation.Nullable;
import java.util.Map;

/** Small scopes the compiler chains together. */
public final class Scopes
{
    private Scopes() {}

    /** Names to slots of one kind (params or vars). Subject prefixes other than Self are not answered here. */
    public static Scope slots(Object2IntMap<String> slots, int kind, DepClass dep)
    {
        return (name, subject) ->
        {
            if (subject != Symbol.S_SELF) return null;
            int slot = slots.getOrDefault(name, -1);
            return slot < 0 ? null : new Node.Sym(new Symbol(kind, subject, slot, 0, dep, name));
        };
    }

    /** Names bound to already-parsed nodes: bundle params, inlined at link time. */
    public static Scope nodes(Map<String, Node> bound)
    {
        return (name, subject) -> subject == Symbol.S_SELF ? bound.get(name) : null;
    }

    /** An owned entity's states: {@code State} reads the current one, each state name is its index. */
    public static Scope states(String[] names)
    {
        Object2IntOpenHashMap<String> index = new Object2IntOpenHashMap<>();
        index.defaultReturnValue(-1);
        for (int i = 0; i < names.length; i++) index.put(names[i], i);
        return new Scope()
        {
            @Nullable
            @Override
            public Node resolve(String name, int subject)
            {
                if (name.equals("State")) return new Node.Sym(new Symbol(Symbol.K_STATE, subject, 0, 0, DepClass.LIVE, name));
                int i = subject == Symbol.S_SELF ? index.getInt(name) : -1;
                return i < 0 ? null : new Node.Num(i);
            }
        };
    }

    /** {@code Hit.Amount}, {@code Hit.Removed}, {@code Hit.Timing}, {@code Hit.Angle}: inside a defence's hooks only. */
    public static final Scope HIT = (name, subject) ->
    {
        if (subject != Symbol.S_SELF || !name.startsWith("Hit.")) return null;
        int index = switch (name.substring(4))
        {
            case "Amount" -> Symbol.HIT_AMOUNT;
            case "Removed" -> Symbol.HIT_REMOVED;
            case "Timing" -> Symbol.HIT_TIMING;
            case "Angle" -> Symbol.HIT_ANGLE;
            default -> -1;
        };
        return index < 0 ? null : new Node.Sym(new Symbol(Symbol.K_HIT, subject, index, 0, DepClass.LIVE, name));
    };

    /** {@code Stacks}, inside a modifier's own formulas. */
    public static final Scope STACKS = (name, subject) ->
        name.equals("Stacks") && subject == Symbol.S_SELF ? new Node.Sym(new Symbol(Symbol.K_STACKS, subject, 0, 0, DepClass.BAKE, name)) : null;
}
