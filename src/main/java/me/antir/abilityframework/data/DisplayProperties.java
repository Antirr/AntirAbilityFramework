package me.antir.abilityframework.data;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * What a menu or HUD shows for an asset, kept apart from what it does:
 * <pre>
 * "DisplayProperties": { "Name": "server.attributes.Strength.name", "Description": "...", "Icon": "Icons/...png" }
 * </pre>
 * {@code Name} and {@code Description} are a {@code server.} translation key or plain text; every field is optional.
 */
public final class DisplayProperties
{
    public static final BuilderCodec<DisplayProperties> CODEC = BuilderCodec.builder(DisplayProperties.class, DisplayProperties::new)
        .append(new KeyedCodec<>("Name", Codec.STRING), (d, v) -> d.name = v, d -> d.name).add()
        .append(new KeyedCodec<>("Description", Codec.STRING), (d, v) -> d.description = v, d -> d.description).add()
        .append(new KeyedCodec<>("Icon", Codec.STRING), (d, v) -> d.icon = v, d -> d.icon).add()
        .build();

    public static final DisplayProperties NONE = new DisplayProperties();

    @Nullable
    private String name;
    @Nullable
    private String description;
    @Nullable
    private String icon;

    public DisplayProperties() {}

    public DisplayProperties(@Nullable String name, @Nullable String description, @Nullable String icon)
    {
        this.name = name;
        this.description = description;
        this.icon = icon;
    }

    @Nullable
    public String getName() {
        return name;
    }

    @Nullable
    public String getDescription() {
        return description;
    }

    @Nullable
    public String getIcon() {
        return icon;
    }

    /** The name, or {@code fallback} when none is authored. */
    @Nonnull
    public String nameOr(@Nonnull String fallback) {
        return isSet(name) ? name : fallback;
    }

    /** The description, or {@code fallback} when none is authored. */
    @Nonnull
    public String descriptionOr(@Nonnull String fallback) {
        return isSet(description) ? description : fallback;
    }

    /** The icon path, or {@code fallback} when none is authored. */
    public String iconOr(String fallback) {
        return isSet(icon) ? icon : fallback;
    }

    private static boolean isSet(@Nullable String s) {
        return s != null && !s.isBlank();
    }
}
