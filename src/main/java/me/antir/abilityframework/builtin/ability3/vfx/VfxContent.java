package me.antir.abilityframework.builtin.ability3.vfx;

import com.hypixel.hytale.protocol.Color;
import me.antir.abilityframework.builtin.ability3.core.vfx.ParticleColors;

/**
 * The content kits' named particle tints (Super Saiyan gold, the ARCANE technique
 * colours), registered into the core {@link ParticleColors} registry at bootstrap —
 * content owns its colour vocabulary, core owns only the parse/registry mechanism.
 */
public final class VfxContent
{
    private VfxContent()
    {
    }

    public static void bootstrap()
    {
        named(ParticleColors.rgb(0xFF, 0xD2, 0x28), "gold", "ssj", "supersaiyan", "super_saiyan");
        named(ParticleColors.rgb(0x5A, 0xDC, 0xFF), "cyan", "cursed", "cursed_energy", "ce");
        named(ParticleColors.rgb(0x2E, 0x7C, 0xFF), "blue", "lapse", "pull_orb");
        named(ParticleColors.rgb(0xFF, 0x3C, 0x28), "red", "reversal", "push_orb");
        named(ParticleColors.rgb(0x9A, 0x32, 0xE6), "purple", "hollow", "void_burst");
        named(ParticleColors.rgb(0xE6, 0x2A, 0x2A), "cleave", "dismantle");
    }

    private static void named(Color color, String... names)
    {
        for (String name : names) ParticleColors.registerNamed(name, color);
    }
}
