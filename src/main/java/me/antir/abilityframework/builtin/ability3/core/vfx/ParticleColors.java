package me.antir.abilityframework.builtin.ability3.core.vfx;

import com.hypixel.hytale.protocol.Color;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Resolves a colour spec — a {@code "#RRGGBB"} / {@code "RRGGBB"} hex string or a named
 * preset — into the protocol {@link Color} (three RGB bytes). The engine's particle
 * spawn packets carry an optional tint; supplying one lets a single neutral/white base
 * system be recoloured into themed variants instead of authoring one asset per colour.
 *
 * <p>Named tints live in a registry the CONTENT layer populates at bootstrap
 * ({@link #registerNamed} — see {@code vfx.VfxContent} for the kit colours), so core
 * carries only the mechanism; a content pack contributes its own names without touching
 * shared code. Names are verbatim/case-sensitive like every other authored key.
 *
 * <p>A null/blank spec returns {@code null}, which the engine reads as "use the system's
 * own animation colours" — so an un-tinted spawn looks exactly as authored.
 */
public final class ParticleColors
{
    private static final Map<String, Color> NAMED = new ConcurrentHashMap<>();

    static
    {
        registerNamed("white", rgb(0xF5, 0xF7, 0xFF));
    }

    private ParticleColors()
    {
    }

    /** Parses a hex or named spec; returns null for null/blank/invalid input. */
    public static Color parse(String spec)
    {
        if (spec == null) return null;
        String s = spec.trim();
        if (s.isEmpty()) return null;

        Color named = named(s);
        if (named != null) return named;

        if (s.charAt(0) == '#') s = s.substring(1);
        if (s.length() != 6) return null;
        try {
            int rgb = Integer.parseInt(s, 16);
            return rgb((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** RGB (0-255 each) to a protocol {@link Color}; values are stored as signed bytes. */
    public static Color rgb(int r, int g, int b)
    {
        return new Color((byte) (r & 0xFF), (byte) (g & 0xFF), (byte) (b & 0xFF));
    }

    /** Contributes a named tint (verbatim key); content packs register theirs at bootstrap. */
    public static void registerNamed(String name, Color color)
    {
        NAMED.put(name, color);
    }

    /** A registered named tint, or null for an unknown name so {@link #parse} falls to hex. */
    public static Color named(String name) {
        return NAMED.get(name);
    }
}
