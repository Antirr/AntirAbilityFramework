package me.antir.abilityframework.builtin.ability7.asset;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;

import javax.annotation.Nullable;

/**
 * {@code "TranslationProperties": { "Name": "server.ability7.abilities.X.name", "Description": "..." }},
 * the same block an item carries. The values are translation keys into a {@code .lang} file
 * ({@code server.lang} key {@code ability7.abilities.X.name} is read as {@code server.ability7.abilities.X.name}).
 * Absent keys default to {@code server.ability7.<kind>.<Id>.name} / {@code .description}.
 */
public final class A7Translation
{
    public static final BuilderCodec<A7Translation> CODEC = BuilderCodec.builder(A7Translation.class, A7Translation::new)
        .append(new KeyedCodec<>("Name", Codec.STRING), (t, v) -> t.name = v, t -> t.name).add()
        .append(new KeyedCodec<>("Description", Codec.STRING), (t, v) -> t.description = v, t -> t.description).add()
        .build();

    @Nullable
    String name;
    @Nullable
    String description;

    /** The name's translation key. */
    public static String nameKey(@Nullable A7Translation t, String kind, String id) {
        return t != null && t.name != null ? t.name : "server.ability7." + kind + "." + id + ".name";
    }

    public static String descriptionKey(@Nullable A7Translation t, String kind, String id) {
        return t != null && t.description != null ? t.description : "server.ability7." + kind + "." + id + ".description";
    }
}
