package me.antir.abilityframework.builtin.ability7.compile;

import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * The press tokens {@code Specials} spell their keys with. A move names the token its press leaves
 * ({@code Token}, and {@code Charge.Token} for a held release); a special that plays leaves its own
 * {@code C<slot>}, so one pattern can follow another ({@code C0 L}); {@code P} is left by an op (a parry).
 *
 * <p>The numbers are ArcaneContent's combat alphabet, so a pattern saved there means the same here.
 */
public final class Tokens
{
    private Tokens() {}

    public static final byte NONE = 0;
    public static final byte LIGHT = 1;
    public static final byte HEAVY = 2;
    public static final byte LIGHT_BASH = 3;
    public static final byte HEAVY_BASH = 4;
    public static final byte LIGHT_HOLD = 5;
    public static final byte HEAVY_HOLD = 6;
    public static final byte PARRY = 9;
    /** {@code C<n>} = {@code COMBO_BASE + n}: special slot n played. */
    public static final byte COMBO_BASE = 10;
    public static final int MAX_COMBOS = 6;
    public static final int MAX_KEYS = 6;

    public static boolean isCombo(byte t) {
        return t >= COMBO_BASE && t < COMBO_BASE + MAX_COMBOS;
    }

    public static byte combo(int slot) {
        return slot >= 0 && slot < MAX_COMBOS ? (byte) (COMBO_BASE + slot) : NONE;
    }

    /** The token a press of a move whose plain token is {@code token} leaves when it was held (L to L^, H to H^). */
    public static byte held(byte token)
    {
        if (token == LIGHT) return LIGHT_HOLD;
        if (token == HEAVY) return HEAVY_HOLD;
        return token;
    }

    /** One token's name: L, H, LB, HB, L^, H^, P, C0..C5; null when unknown. */
    @Nullable
    public static String name(byte t)
    {
        return switch (t)
        {
            case LIGHT -> "L";
            case HEAVY -> "H";
            case LIGHT_BASH -> "LB";
            case HEAVY_BASH -> "HB";
            case LIGHT_HOLD -> "L^";
            case HEAVY_HOLD -> "H^";
            case PARRY -> "P";
            default -> isCombo(t) ? "C" + (t - COMBO_BASE) : null;
        };
    }

    /** One token by name, or {@link #NONE}. */
    public static byte of(@Nullable String name)
    {
        if (name == null) return NONE;
        byte[] t = parse(name);
        return t != null && t.length == 1 ? t[0] : NONE;
    }

    /**
     * Tokens oldest first, greedy and space-optional: {@code "L L H"}, {@code "LLH"}, {@code "C0 L"}, {@code "H^ LB"}.
     * Null when anything is not a token or there are more than {@link #MAX_KEYS}.
     */
    @Nullable
    public static byte[] parse(String text)
    {
        byte[] out = new byte[MAX_KEYS];
        int n = 0;
        for (int i = 0; i < text.length(); i++)
        {
            char c = text.charAt(i);
            if (c == ' ' || c == '-' || c == ',') continue;
            byte t;
            char next = i + 1 < text.length() ? text.charAt(i + 1) : 0;
            if (c == 'L' || c == 'H')
            {
                boolean light = c == 'L';
                if (next == 'B')
                {
                    t = light ? LIGHT_BASH : HEAVY_BASH;
                    i++;
                }
                else if (next == '^')
                {
                    t = light ? LIGHT_HOLD : HEAVY_HOLD;
                    i++;
                }
                else t = light ? LIGHT : HEAVY;
            }
            else if (c == 'P') t = PARRY;
            else if (c == 'C' && next >= '0' && next < '0' + MAX_COMBOS)
            {
                t = combo(next - '0');
                i++;
            }
            else return null;
            if (n == MAX_KEYS) return null;
            out[n++] = t;
        }
        return Arrays.copyOf(out, n);
    }

    public static String format(byte[] keys)
    {
        StringBuilder s = new StringBuilder();
        for (byte k : keys)
        {
            String name = name(k);
            s.append(s.isEmpty() ? "" : " ").append(name != null ? name : "?");
        }
        return s.toString();
    }

    /**
     * A pattern that can fire: 1 to {@link #MAX_KEYS} keys, ending on a press (not on P or a special, which no
     * press completes), and at least {@code minKeys} long unless it names a special (a follow-up like {@code C0 L}).
     */
    public static boolean legal(byte[] keys, int minKeys)
    {
        if (keys.length == 0 || keys.length > MAX_KEYS) return false;
        byte last = keys[keys.length - 1];
        if (last == PARRY || isCombo(last) || name(last) == null) return false;
        if (keys.length >= minKeys) return true;
        for (byte k : keys)
        {
            if (isCombo(k)) return true;
        }
        return false;
    }
}
