package me.antir.abilityframework.builtin.ability.data.fx;

import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;

import javax.annotation.Nullable;

/**
 * Who receives a client-side effect. The server cannot know a player's camera perspective, so
 * first/third person is expressed as ownership instead: pair a {@code Self} cue with an {@code Others}
 * flourish to reproduce the native {@code FirstPersonParticles}/{@code Particles} split.
 */
public enum Audience
{
    /** Everyone within range, the subject included. The default. */
    All,
    /** Only the subject, if a player ({@code "FirstPerson"}). Bypasses range. */
    Self,
    /** Everyone within range except the subject ({@code "ThirdPerson"}). */
    Others;

    /** Reads an {@code Audience} field; an unrecognised spelling is a load error. */
    public static Audience of(@Nullable BsonDocument config, String field, AbilityCompile out, Audience fallback)
    {
        String authored = Bson.str(config, field, null);
        if (authored == null || authored.isEmpty()) return fallback;

        if ("All".equalsIgnoreCase(authored) || "Everyone".equalsIgnoreCase(authored)) return All;
        if ("Self".equalsIgnoreCase(authored) || "FirstPerson".equalsIgnoreCase(authored)) return Self;
        if ("Others".equalsIgnoreCase(authored) || "ThirdPerson".equalsIgnoreCase(authored)) return Others;

        out.error(field, "'" + authored + "' is not an audience; write \"All\", \"Self\""
            + " (\"FirstPerson\") or \"Others\" (\"ThirdPerson\")");
        return fallback;
    }
}
