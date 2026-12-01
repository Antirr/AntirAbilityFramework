package me.antir.abilityframework.builtin.ability7.expr;

import me.antir.abilityframework.builtin.ability7.core.Symbols;

import javax.annotation.Nullable;
import java.util.Set;

/**
 * The last scope in every chain: names the framework defines. A user param or var with one of these
 * names is a load error ({@link #isReserved}), so a formula never silently reads the wrong thing.
 */
public final class Builtins implements Scope
{
    /** What the built-ins need to resolve names that point into asset stores and config. */
    public interface Lookups
    {
        /** Engine stat index, or -1. */
        int statIndex(String id);

        /** Ability asset index, or -1. */
        int abilityIndex(String id);

        /** Native entity effect index, or -1. */
        default int effectIndex(String id) {
            return -1;
        }

        /** Config slot for a dotted key, or -1. */
        int configSlot(String key);

        /** Interned id for a group or status name; never fails. */
        int intern(String id);

        /** An extension term's resolver for a prefix ({@code Vow}), or null. */
        @Nullable
        TermResolver term(String prefix);
    }

    @FunctionalInterface
    public interface TermResolver
    {
        /** @return the symbol, or null when the rest of the name means nothing to this term */
        @Nullable
        Symbol resolve(String rest, int subject);
    }

    private static final Set<String> RESERVED = Set.of(
        "Level", "Charge", "Chain", "ChargeTime", "ChargeProgress", "ChargeRatio", "Age", "Stacks", "State", "Distance", "AirTime", "Random", "Found", "PosX", "PosY", "PosZ",
        "Airborne", "Grounded", "Sneaking", "Running", "Jumping", "Swimming", "Flying", "Gliding",
        "Hostile", "Friendly", "Player", "Npc", "IsSelf", "IsOwner", "Owned", "Alive",
        "Stat", "Config", "Self", "Owner", "Target", "Caster", "GroupCount", "Status", "Active", "Focused", "true", "false", "pi");

    private final Lookups lookups;

    public Builtins(Lookups lookups) {
        this.lookups = lookups;
    }

    public static boolean isReserved(String name)
    {
        int dot = name.indexOf('.');
        return RESERVED.contains(dot < 0 ? name : name.substring(0, dot));
    }

    @Nullable
    @Override
    public Node resolve(String name, int subject)
    {
        Symbol s = symbol(name, subject);
        return s != null ? new Node.Sym(s) : null;
    }

    @Nullable
    private Symbol symbol(String name, int subject)
    {
        switch (name)
        {
            case "Level": return sym(Symbol.K_LEVEL, subject, 0, DepClass.LEVEL, name);
            case "Charge": return sym(Symbol.K_CHARGE, subject, 0, DepClass.CAST, name);
            case "ChargeTime": return sym(Symbol.K_CHARGE_TIME, subject, 0, DepClass.CAST, name);
            case "ChargeProgress": return sym(Symbol.K_CHARGE_PROGRESS, subject, 0, DepClass.LIVE, name);
            case "ChargeRatio": return sym(Symbol.K_CHARGE_RATIO, subject, 0, DepClass.CAST, name);
            case "Chain": return sym(Symbol.K_CHAIN, subject, 0, DepClass.CAST, name);
            case "Age": return sym(Symbol.K_AGE, subject, 0, DepClass.LIVE, name);
            case "AirTime": return sym(Symbol.K_AIR_TIME, subject, 0, DepClass.LIVE, name);
            case "Random": return sym(Symbol.K_RANDOM, Symbol.S_SELF, 0, DepClass.LIVE, name);
            case "Found": return sym(Symbol.K_FOUND, Symbol.S_SELF, 0, DepClass.LIVE, name);
            case "Focused": return sym(Symbol.K_FOCUSED, Symbol.S_SELF, 0, DepClass.LIVE, name);
            case "Distance": return sym(Symbol.K_DISTANCE, Symbol.S_TARGET, 0, DepClass.TARGET, name);
            case "PosX": return sym(Symbol.K_POSITION, subject, 0, DepClass.LIVE, name);
            case "PosY": return sym(Symbol.K_POSITION, subject, 1, DepClass.LIVE, name);
            case "PosZ": return sym(Symbol.K_POSITION, subject, 2, DepClass.LIVE, name);
            case "Airborne": return sym(Symbol.K_MOVEMENT, subject, Symbol.M_AIRBORNE, DepClass.LIVE, name);
            case "Grounded": return sym(Symbol.K_MOVEMENT, subject, Symbol.M_GROUNDED, DepClass.LIVE, name);
            case "Sneaking": return sym(Symbol.K_MOVEMENT, subject, Symbol.M_SNEAKING, DepClass.LIVE, name);
            case "Running": return sym(Symbol.K_MOVEMENT, subject, Symbol.M_RUNNING, DepClass.LIVE, name);
            case "Jumping": return sym(Symbol.K_MOVEMENT, subject, Symbol.M_JUMPING, DepClass.LIVE, name);
            case "Swimming": return sym(Symbol.K_MOVEMENT, subject, Symbol.M_SWIMMING, DepClass.LIVE, name);
            case "Flying": return sym(Symbol.K_MOVEMENT, subject, Symbol.M_FLYING, DepClass.LIVE, name);
            case "Gliding": return sym(Symbol.K_MOVEMENT, subject, Symbol.M_GLIDING, DepClass.LIVE, name);
            case "Hostile": return relation(Symbol.R_HOSTILE, name);
            case "Friendly": return relation(Symbol.R_FRIENDLY, name);
            case "Player": return relation(Symbol.R_PLAYER, name);
            case "Npc": return relation(Symbol.R_NPC, name);
            case "IsSelf": return relation(Symbol.R_SELF, name);
            case "IsOwner": return relation(Symbol.R_OWNER, name);
            case "Owned": return relation(Symbol.R_OWNED, name);
            case "Alive": return relation(Symbol.R_ALIVE, name);
            default: break;
        }

        int dot = name.indexOf('.');
        if (dot < 0) return null;
        String head = name.substring(0, dot);
        String rest = name.substring(dot + 1);
        switch (head)
        {
            case "Stat":
            {
                boolean max = rest.endsWith(".Max");
                String id = max ? rest.substring(0, rest.length() - 4) : rest;
                int index = lookups.statIndex(id);
                if (index < 0) throw new ExprException("unknown stat '" + id + "'");
                return sym(max ? Symbol.K_STAT_MAX : Symbol.K_STAT, subject, index, DepClass.LIVE, name);
            }
            case "Config":
            {
                int slot = lookups.configSlot(rest);
                if (slot < 0) throw new ExprException("unknown config key '" + rest + "'");
                return new Symbol(Symbol.K_CONFIG, subject, slot, 0, DepClass.BAKE, name);
            }
            default:
            {
                TermResolver term = lookups.term(head);
                return term != null ? term.resolve(rest, subject) : null;
            }
        }
    }

    @Nullable
    @Override
    public Node call(String name, String[] args, int subject)
    {
        if (args.length != 1) return null;
        String arg = args[0];
        switch (name)
        {
            case "Level":
            {
                int index = lookups.abilityIndex(arg);
                if (index < 0) throw new ExprException("Level(" + arg + "): unknown ability");
                return new Node.Sym(new Symbol(Symbol.K_LEVEL_OF, subject, index, 0, DepClass.BAKE, name + "(" + arg + ")"));
            }
            case "GroupCount":
                return new Node.Sym(new Symbol(Symbol.K_GROUP_COUNT, subject, lookups.intern(arg), 0, DepClass.LIVE, name + "(" + arg + ")"));
            case "Active":
                return new Node.Sym(new Symbol(Symbol.K_ACTIVE, Symbol.S_SELF, lookups.intern(arg), 0, DepClass.LIVE, name + "(" + arg + ")"));
            case "Status":
                return new Node.Sym(new Symbol(Symbol.K_STATUS, subject, lookups.intern(arg), 0, subject == Symbol.S_TARGET ? DepClass.TARGET : DepClass.LIVE, name + "(" + arg + ")"));
            case "Effect":
            {
                int effect = lookups.effectIndex(arg);
                if (effect < 0) throw new ExprException("Effect(" + arg + "): unknown entity effect");
                return new Node.Sym(new Symbol(Symbol.K_EFFECT, subject, effect, 0, subject == Symbol.S_TARGET ? DepClass.TARGET : DepClass.LIVE, name + "(" + arg + ")"));
            }
            case "Cooling":
            {
                // Others = every learned ability but this one; an ability id = that ability; anything else a label.
                if (arg.equals("Others")) return new Node.Sym(new Symbol(Symbol.K_COOLING, Symbol.S_SELF, 0, Symbol.COOLING_OTHERS, DepClass.LIVE, name + "(" + arg + ")"));
                int ability = lookups.abilityIndex(arg);
                if (ability >= 0) return new Node.Sym(new Symbol(Symbol.K_COOLING, Symbol.S_SELF, ability, Symbol.COOLING_ABILITY, DepClass.LIVE, name + "(" + arg + ")"));
                int bit = Symbols.labelBit(arg);
                if (bit < 0) throw new ExprException("Cooling(" + arg + "): no label room left");
                return new Node.Sym(new Symbol(Symbol.K_COOLING, Symbol.S_SELF, bit, Symbol.COOLING_LABEL, DepClass.LIVE, name + "(" + arg + ")"));
            }
            default:
                return null;
        }
    }

    private static Symbol sym(int kind, int subject, int index, DepClass dep, String name) {
        return new Symbol(kind, subject, index, 0, subject == Symbol.S_TARGET ? dep.max(DepClass.TARGET) : dep, name);
    }

    private static Symbol relation(int which, String name) {
        return new Symbol(Symbol.K_RELATION, Symbol.S_TARGET, which, 0, DepClass.TARGET, name);
    }
}
