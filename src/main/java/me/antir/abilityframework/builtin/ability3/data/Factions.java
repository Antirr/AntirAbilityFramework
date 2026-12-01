package me.antir.abilityframework.builtin.ability3.data;

import com.hypixel.hytale.server.core.asset.type.attitude.Attitude;

import java.util.HashMap;
import java.util.Map;

/**
 * Global, code-defined faction RELATIONS — how members of faction A regard faction B when they are
 * not already same-faction or same-flock (those are friendly by default in the attitude provider).
 * Symmetric; faction names match verbatim. Relations are server config, not per-cast, so they are declared in
 * code (plugin setup, a content bootstrap, or a future asset) rather than authored on an ability.
 *
 * <p>An unset pair returns {@code null} → the attitude provider falls through to the role's default,
 * so a faction you have not declared hostility toward does not suppress a wild mob's normal aggro.
 */
public final class Factions
{
    private static final Map<String, Map<String, Attitude>> RELATIONS = new HashMap<>();

    private Factions() {}

    private static String key(String s) {
        return s == null ? "" : s;
    }

    /** Declares a symmetric relation between two factions (overwrites any prior). */
    public static void setRelation(String a, String b, Attitude attitude)
    {
        String ka = key(a);
        String kb = key(b);
        RELATIONS.computeIfAbsent(ka, k -> new HashMap<>()).put(kb, attitude);
        RELATIONS.computeIfAbsent(kb, k -> new HashMap<>()).put(ka, attitude);
    }

    public static void setHostile(String a, String b) {
        setRelation(a, b, Attitude.HOSTILE);
    }

    public static void setFriendly(String a, String b) {
        setRelation(a, b, Attitude.FRIENDLY);
    }

    /** The declared relation between two factions, or {@code null} if none (→ fall through). */
    public static Attitude relation(String a, String b)
    {
        Map<String, Attitude> m = RELATIONS.get(key(a));
        return m != null ? m.get(key(b)) : null;
    }

    /** Drops all declared relations (e.g. on a config reload). */
    public static void clear() {
        RELATIONS.clear();
    }
}
