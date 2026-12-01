package me.antir.abilityframework.builtin.ability.data.fx;

import com.hypixel.hytale.protocol.Color;

import javax.annotation.Nullable;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * An authored particle tint: {@code "#66CCFF"} or a name a host project registered. Null means no
 * tint, and the client uses the particle system's own colours.
 */
public final class Tint
{
    private static final Map<String, Color> NAMED = new ConcurrentHashMap<>();

    private Tint() {}

    /** Parses a hex or named spec; null for blank or malformed. */
    @Nullable
    public static Color of(@Nullable String spec)
    {
        if (spec == null) return null;

        String text = spec.trim();
        if (text.isEmpty()) return null;

        Color named = NAMED.get(text);
        if (named != null) return named;

        if (text.charAt(0) == '#') text = text.substring(1);
        if (text.length() != 6) return null;

        try
        {
            int rgb = Integer.parseInt(text, 16);
            return rgb((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF);
        }
        catch (NumberFormatException malformed)
        {
            return null;
        }
    }

    /** 0-255 per channel into the protocol's three signed bytes. */
    public static Color rgb(int red, int green, int blue)
    {
        return new Color((byte) (red & 0xFF), (byte) (green & 0xFF), (byte) (blue & 0xFF));
    }

    /** Registers a named colour (case-sensitive), e.g. a host palette at bootstrap. */
    public static void register(String name, Color colour)
    {
        if (name != null && !name.isEmpty() && colour != null) NAMED.put(name, colour);
    }
}
