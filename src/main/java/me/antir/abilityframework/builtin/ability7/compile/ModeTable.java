package me.antir.abilityframework.builtin.ability7.compile;

import me.antir.abilityframework.builtin.ability7.expr.Expr;
import me.antir.abilityframework.builtin.ability7.runtime.Hook;

import javax.annotation.Nullable;

/**
 * An ability's modes (compiled from {@code "Modes"}): exactly one is CHOSEN, and the choice is kept in a
 * hidden var so it outlives the cast and the session. A mode whose {@code Requires} or {@code Open} is
 * false is not in force; the first mode (the fallback) runs in its place, and the choice itself is
 * untouched, so the caster is back on it the moment it opens again.
 *
 * <p>A toggle is a switch under one mode; several may be lit at once. Each has its own hidden var.
 * {@code Requires} gates choosing (a level gate); {@code Open} gates working (burnout closing it).
 *
 * <p>Tasks are the work: each runs on its own {@code Every} while a move with {@code Active.Modes}
 * is active, and only while its mode (and toggle) is in force. They are compiled once here and added
 * to every such move's timers.
 */
public final class ModeTable
{
    public final String[] names;
    /** Display name (a {@code server.} key or plain text) and detail per mode; detail may be null. */
    public final String[] display;
    public final String[] detail;
    /** Null = always. */
    public final Expr[] requires;
    /** Var slot holding the chosen mode's index. */
    public final int modeVar;
    /** 1 when mode i is the one in force (chosen, required and open; or the fallback standing in). */
    public final Expr[] inForce;
    /** Native entity effect shown while mode i is in force during a Modes move (-1 none). */
    public final int[] effect;

    public final String[] toggleNames;
    public final String[] toggleDisplay;
    public final int[] toggleMode;
    public final int[] toggleVar;
    public final Expr[] toggleRequires;
    /** 1 when toggle t is lit, required, open and its mode is in force. */
    public final Expr[] toggleOn;
    /** Native entity effect shown while toggle t is on (-1 none). */
    public final int[] toggleEffect;

    // ---- what a menu shows (the radial's mode and toggle wheels) ----
    /** Per mode: {@code Display.Icon}, else its {@code Effect}'s status icon, or null. */
    public String[] icon = new String[0];
    /** Per mode: 1 when it would be in force if chosen ({@code Requires} and {@code Open}). */
    public Expr[] usable = new Expr[0];
    /** Per toggle: {@code Description} (a {@code server.} key or plain text), or null. */
    public String[] toggleDetail = new String[0];
    public String[] toggleIcon = new String[0];
    /** Per toggle: 1 when it would work if lit and its mode were in force ({@code Requires} and {@code Open}). */
    public Expr[] toggleUsable = new Expr[0];

    /** Every task of every mode and toggle; each hook already checks its own mode/toggle first. */
    Expr[] taskIntervals = new Expr[0];
    Hook[] taskHooks = new Hook[0];

    ModeTable(String[] names, String[] display, String[] detail, Expr[] requires, int modeVar, Expr[] inForce, int[] effect,
              String[] toggleNames, String[] toggleDisplay, int[] toggleMode, int[] toggleVar, Expr[] toggleRequires, Expr[] toggleOn, int[] toggleEffect)
    {
        this.effect = effect;
        this.toggleEffect = toggleEffect;
        this.names = names;
        this.display = display;
        this.detail = detail;
        this.requires = requires;
        this.modeVar = modeVar;
        this.inForce = inForce;
        this.toggleNames = toggleNames;
        this.toggleDisplay = toggleDisplay;
        this.toggleMode = toggleMode;
        this.toggleVar = toggleVar;
        this.toggleRequires = toggleRequires;
        this.toggleOn = toggleOn;
    }

    void shown(String[] icon, Expr[] usable, String[] toggleDetail, String[] toggleIcon, Expr[] toggleUsable)
    {
        this.icon = icon;
        this.usable = usable;
        this.toggleDetail = toggleDetail;
        this.toggleIcon = toggleIcon;
        this.toggleUsable = toggleUsable;
    }

    /** The chosen mode in an ability instance's vars (0, the fallback, when the slot is missing). */
    public int chosen(float[] vars) {
        return modeVar >= 0 && modeVar < vars.length && names.length > 0 ? Math.floorMod(Math.round(vars[modeVar]), names.length) : 0;
    }

    /** Whether toggle {@code t}'s switch is lit in an ability instance's vars, working or not. */
    public boolean lit(float[] vars, int t) {
        return toggleVar[t] >= 0 && toggleVar[t] < vars.length && vars[toggleVar[t]] != 0f;
    }

    public int modeIndex(String name)
    {
        for (int i = 0; i < names.length; i++)
        {
            if (names[i].equals(name)) return i;
        }
        return -1;
    }

    public int toggleIndex(String name)
    {
        for (int i = 0; i < toggleNames.length; i++)
        {
            if (toggleNames[i].equals(name)) return i;
        }
        return -1;
    }

    public int taskCount() {
        return taskHooks.length;
    }

    @Nullable
    public Expr requires(int mode) {
        return requires[mode];
    }
}
