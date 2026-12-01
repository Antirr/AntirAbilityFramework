package me.antir.abilityframework.builtin.ability7.runtime;

import me.antir.abilityframework.builtin.ability7.compile.ModeTable;
import me.antir.abilityframework.builtin.ability7.component.CastState;

/**
 * What a player sees of an ability's modes while a {@code Modes} move is active: the effect of the mode
 * in force (and of each toggle that is on) stays on them, and a notification plus a chat line name the
 * mode in force when the channel starts and whenever it changes without being chosen (burnout closing
 * the chosen mode, the fallback standing in, the mode reopening). A switch the player made is told by
 * the {@code Mode} op instead. Everything comes off when the move ends.
 */
public final class ModeDisplay
{
    /** Detail under the mode standing in while the chosen one is closed. */
    public static final String STANDING_IN = "server.ability7.modes.standingIn";
    /** Detail under a mode just chosen that is closed right now. */
    public static final String CLOSED = "server.ability7.modes.closed";
    public static final String ON = "server.ability7.modes.on";
    public static final String OFF = "server.ability7.modes.off";

    private ModeDisplay() {}

    /** Brings what is shown in line with what is in force. Called every active tick of a Modes move. */
    static void update(EffectContext ctx, CastState.Lane lane)
    {
        ModeTable t = ctx.ability != null ? ctx.ability.modes : null;
        if (t == null) return;
        int mode = inForce(ctx, t);
        int chosen = chosen(ctx, t);
        // A switch the player made was announced by the Mode op; only the first show and changes nobody chose are told here.
        boolean byChoice = lane.shownMode >= 0 && chosen != lane.shownChosen;
        lane.shownChosen = chosen;
        if (mode != lane.shownMode)
        {
            if (lane.shownMode >= 0) effect(ctx, t.effect[lane.shownMode], false);
            if (mode >= 0)
            {
                effect(ctx, t.effect[mode], true);
                if (!byChoice)
                {
                    String detail = chosen != mode ? STANDING_IN : t.detail[mode];
                    Presentation.notify(ctx.access, ctx.caster, t.display[mode], detail);
                    Presentation.chat(ctx.access, ctx.caster, ctx.ability.id, t.display[mode], chosen != mode ? STANDING_IN : null);
                }
            }
            lane.shownMode = mode;
        }
        long on = 0L;
        for (int i = 0; i < t.toggleOn.length && i < 64; i++)
        {
            if (t.toggleOn[i].test(ctx)) on |= 1L << i;
        }
        long changed = on ^ lane.shownToggles;
        for (int i = 0; changed != 0L && i < 64; i++)
        {
            if ((changed & (1L << i)) == 0L) continue;
            effect(ctx, t.toggleEffect[i], (on & (1L << i)) != 0L);
        }
        lane.shownToggles = on;
    }

    /** Takes everything shown off. Called when the move ends. */
    static void clear(EffectContext ctx, CastState.Lane lane)
    {
        ModeTable t = ctx.ability != null ? ctx.ability.modes : null;
        if (t == null) return;
        if (lane.shownMode >= 0 && lane.shownMode < t.effect.length) effect(ctx, t.effect[lane.shownMode], false);
        for (int i = 0; lane.shownToggles != 0L && i < t.toggleEffect.length && i < 64; i++)
        {
            if ((lane.shownToggles & (1L << i)) != 0L) effect(ctx, t.toggleEffect[i], false);
        }
        lane.shownMode = -1;
        lane.shownToggles = 0L;
    }

    private static int inForce(EffectContext ctx, ModeTable t)
    {
        for (int i = 0; i < t.inForce.length; i++)
        {
            if (t.inForce[i].test(ctx)) return i;
        }
        return -1;
    }

    private static int chosen(EffectContext ctx, ModeTable t) {
        return t.modeVar >= 0 && t.modeVar < ctx.vars.length ? Math.round(ctx.vars[t.modeVar]) : 0;
    }

    private static void effect(EffectContext ctx, int index, boolean on)
    {
        if (index < 0 || ctx.caster == null) return;
        ctx.sinks().effect(ctx.caster, ctx.caster, index, on ? -1f : Sinks.REMOVE_EFFECT);
    }
}
