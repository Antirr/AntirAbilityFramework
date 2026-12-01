package me.antir.abilityframework.builtin.titles.data;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;

/**
 * Persisted container for admin-created titles.
 * Stored at {@code admin-titles.json} in the plugin data directory (world save).
 * Titles are serialized as standard {@link Title} JSON objects — no separate wrapper class needed.
 */
public class RuntimeTitleConfig
{
    @Nonnull
    public List<Title> titles = new ArrayList<>();

    public static final BuilderCodec<RuntimeTitleConfig> CODEC =
            BuilderCodec.builder(RuntimeTitleConfig.class, RuntimeTitleConfig::new)
                    .append(new KeyedCodec<>("Titles", new ArrayCodec<>(Title.CODEC, Title[]::new)),
                            (config, titleArray) -> config.titles = titleArray != null
                                    ? new ArrayList<>(List.of(titleArray))
                                    : new ArrayList<>(),
                            config -> config.titles.toArray(Title[]::new)).add()
                    .build();
}
