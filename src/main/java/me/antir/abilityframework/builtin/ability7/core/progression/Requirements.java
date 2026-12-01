package me.antir.abilityframework.builtin.ability7.core.progression;

import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.asset.A7AbilityAsset;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.expr.ExprException;
import me.antir.abilityframework.builtin.ability7.expr.Formula;
import me.antir.abilityframework.builtin.ability7.ext.AbilityExtensions;
import me.antir.abilityframework.builtin.ability7.runtime.A7World;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The requirement kinds the framework ships, and the list compiler {@code Unlock.Requires} uses.
 * Each entry is one key naming its kind:
 *
 * <pre>
 * { "Learned": "A7_Pull_Orb" }
 * { "Level": { "Ability": "A7_Pull_Orb", "AtLeast": 5 } }       (learned, at level 5 or more)
 * { "Witnessed": "A7_Domain_Field" }                          (been on the receiving end of it, from someone else)
 * { "Witnessed": { "Ability": "A7_Domain_Field", "Times": 3 } }
 * { "Any": [ ... ] }  { "All": [ ... ] }  { "Not": { ... } }
 * { "Test": "Stat.Health.Max >= 150" }                             (a formula on the entity; params read 0)
 * </pre>
 *
 * Ability ids are kept as text and looked up when asked, so a requirement may name an ability whose
 * file loads later (or not at all, which fails closed with a load warning).
 */
public final class Requirements
{
    public static final Requirement[] NONE = new Requirement[0];

    private Requirements() {}

    public static void register(AbilityExtensions ext)
    {
        ext.requirement("Learned", Requirements::learned);
        ext.requirement("Level", Requirements::level);
        ext.requirement("Witnessed", Requirements::witnessed);
        ext.requirement("All", (body, l) -> all(list(body, l)));
        ext.requirement("Any", (body, l) -> any(list(body, l)));
        ext.requirement("Not", Requirements::not);
        ext.requirement("Test", Requirements::test);
    }

    // ======================== LISTS ========================
    /** A list of one-key entries (or a single entry) to requirements; bad entries are reported and dropped. */
    public static Requirement[] list(@Nullable BsonValue value, Linker l)
    {
        if (value == null || value.isNull()) return NONE;
        List<Requirement> out = new ArrayList<>();
        if (value.isArray())
        {
            for (int i = 0; i < value.asArray().size(); i++)
            {
                l.push("[" + i + "]");
                Requirement r = entry(value.asArray().get(i), l);
                l.pop();
                if (r != null) out.add(r);
            }
        }
        else
        {
            Requirement r = entry(value, l);
            if (r != null) out.add(r);
        }
        return out.toArray(Requirement[]::new);
    }

    @Nullable
    public static Requirement entry(BsonValue value, Linker l)
    {
        if (!value.isDocument() || value.asDocument().size() != 1)
        {
            l.error("a requirement is one key naming its kind, e.g. { \"Level\": { \"Ability\": \"X\", \"AtLeast\": 5 } }");
            return null;
        }
        Map.Entry<String, BsonValue> e = value.asDocument().entrySet().iterator().next();
        Requirement.Compiler compiler = Ability7.extensions().requirement(e.getKey());
        if (compiler == null)
        {
            l.error("unknown requirement '" + e.getKey() + "'");
            return null;
        }
        l.push(e.getKey());
        try
        {
            return compiler.compile(e.getValue(), l);
        }
        finally
        {
            l.pop();
        }
    }

    public static boolean allMet(Requirement[] requirements, Requirement.Check check)
    {
        for (Requirement r : requirements)
        {
            if (!r.met(check)) return false;
        }
        return true;
    }

    // ======================== KINDS ========================
    @Nullable
    private static Requirement learned(BsonValue body, Linker l)
    {
        String id = abilityId(body, l);
        return id == null ? null : new Requirement()
        {
            @Override
            public boolean met(Check c) {
                return c.level(id) > 0;
            }

            @Override
            public String describe() {
                return "Learned " + id;
            }
        };
    }

    @Nullable
    private static Requirement level(BsonValue body, Linker l)
    {
        String id = abilityId(body, l);
        if (id == null) return null;
        int atLeast = Math.max(1, integer(body, "AtLeast", 1, l));
        return new Requirement()
        {
            @Override
            public boolean met(Check c) {
                return c.level(id) >= atLeast;
            }

            @Override
            public String describe() {
                return id + " level " + atLeast;
            }
        };
    }

    @Nullable
    private static Requirement witnessed(BsonValue body, Linker l)
    {
        String id = abilityId(body, l);
        if (id == null) return null;
        int times = Math.max(1, integer(body, "Times", 1, l));
        return new Requirement()
        {
            @Override
            public boolean met(Check c) {
                return c.progress != null && c.progress.witnessed(id) >= times;
            }

            @Override
            public String describe() {
                return "Witnessed " + id + (times > 1 ? " x" + times : "");
            }
        };
    }

    private static Requirement all(Requirement[] parts)
    {
        return new Requirement()
        {
            @Override
            public boolean met(Check c) {
                return allMet(parts, c);
            }

            @Override
            public String describe() {
                return join(parts, " and ");
            }
        };
    }

    private static Requirement any(Requirement[] parts)
    {
        return new Requirement()
        {
            @Override
            public boolean met(Check c)
            {
                for (Requirement r : parts)
                {
                    if (r.met(c)) return true;
                }
                return parts.length == 0;
            }

            @Override
            public String describe() {
                return join(parts, " or ");
            }
        };
    }

    @Nullable
    private static Requirement not(BsonValue body, Linker l)
    {
        Requirement inner = entry(body, l);
        return inner == null ? null : new Requirement()
        {
            @Override
            public boolean met(Check c) {
                return !inner.met(c);
            }

            @Override
            public String describe() {
                return "not " + inner.describe();
            }
        };
    }

    /** A formula over the entity, run in a bare frame (no params, no vars): {@code Stat}, {@code Status}, {@code Level(X)}, terms. */
    @Nullable
    private static Requirement test(BsonValue body, Linker l)
    {
        Expr e;
        try
        {
            e = l.expr(Formula.from(body), null);
        }
        catch (ExprException ex)
        {
            l.error(ex.getMessage());
            return null;
        }
        if (e == null) return null;
        Expr test = e;
        return new Requirement()
        {
            @Override
            public boolean met(Check c)
            {
                A7World world = c.store.getResource(Ability7.worldType());
                EffectContext ctx = world.acquire().bareFrame(c.store, c.access, c.ref);
                try
                {
                    return test.test(ctx);
                }
                finally
                {
                    world.release(ctx);
                }
            }

            @Override
            public String describe() {
                return test.source();
            }
        };
    }

    // ======================== SHARED ========================
    /** {@code "X"} or {@code { "Ability": "X" }}; warns about an id no file defines (it fails closed). */
    @Nullable
    private static String abilityId(BsonValue body, Linker l)
    {
        String id = null;
        if (body.isString()) id = body.asString().getValue();
        else if (body.isDocument() && body.asDocument().isString("Ability")) id = body.asDocument().getString("Ability").getValue();
        if (id == null || id.isEmpty())
        {
            l.error("names no ability: write \"X\" or { \"Ability\": \"X\" }");
            return null;
        }
        // A gen-4 ability answers too (Requirement.Check.level falls back to its library), so only an id neither defines is an error.
        if (A7AbilityAsset.getAssetMap().getAsset(id) == null && !gen4Defines(id))
            l.error("ability '" + id + "' is not defined (the requirement can never be met)");
        return id;
    }

    private static boolean gen4Defines(String id)
    {
        var map = me.antir.abilityframework.builtin.ability.data.asset.AbilityAsset.getAssetMap();
        return map != null && map.getAsset(id) != null;
    }

    private static int integer(BsonValue body, String key, int fallback, Linker l)
    {
        if (!body.isDocument()) return fallback;
        BsonDocument d = body.asDocument();
        BsonValue v = d.get(key);
        if (v == null || v.isNull()) return fallback;
        if (!v.isNumber())
        {
            l.error(key + " must be a number");
            return fallback;
        }
        return v.asNumber().intValue();
    }

    private static String join(Requirement[] parts, String with)
    {
        StringBuilder b = new StringBuilder();
        for (Requirement r : parts)
        {
            if (b.length() > 0) b.append(with);
            String d = r.describe();
            b.append(d != null ? d : "?");
        }
        return b.toString();
    }
}
