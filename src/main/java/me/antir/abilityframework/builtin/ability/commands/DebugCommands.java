package me.antir.abilityframework.builtin.ability.commands;

import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.arguments.system.OptionalArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.CommandBase;
import me.antir.abilityframework.builtin.ability.data.query.QueryDebug;
import me.antir.abilityframework.builtin.ability.systems.CastTrace;
import me.antir.abilityframework.builtin.ability.systems.CombatMarkerDebug;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * {@code /ability debug}: one switch for every ability diagnostic.
 *
 * <ul>
 * <li>Bare, it toggles: all off if any facet is on, else all on. {@code --on=} sets instead.</li>
 * <li>Each named facet ({@code --query}, {@code --engine}, {@code --combat}, {@code --shapes},
 *     {@code --press}) overrides the toggle for itself only, e.g. {@code --combat=false} means all
 *     on except the combat log. {@code --engine} is costly: it lights native hit detection for
 *     every swing in render distance.</li>
 * <li>Values are parsed by hand, not {@code ArgTypes.BOOLEAN}: {@code Boolean.parseBoolean("on")}
 *     is false.</li>
 * </ul>
 */
public final class DebugCommands
{
    private DebugCommands() {}

    private static final String[] YES = {"true", "on", "yes", "1"};
    private static final String[] NO = {"false", "off", "no", "0"};

    public static class Debug extends CommandBase
    {
        private final OptionalArg<String> onArg = this.withOptionalArg("on",
            "Set every facet outright instead of toggling: true/false (or on/off)", ArgTypes.STRING);

        private final OptionalArg<String> queryArg = this.withOptionalArg("query",
            "Draw the shape of every ability sweep as it runs, and report what it took", ArgTypes.STRING);

        private final OptionalArg<String> engineArg = this.withOptionalArg("engine",
            "Also drive the engine's own hit-detection debug, which is what draws melee card arcs."
                + " Lights every swing by every player in render distance", ArgTypes.STRING);

        private final OptionalArg<String> combatArg = this.withOptionalArg("combat",
            "Log what Guard, Parry and Perilous decided about each incoming hit, to the SERVER LOG",
            ArgTypes.STRING);

        private final OptionalArg<String> shapesArg = this.withOptionalArg("shapes",
            "Draw the guard and parry arcs in the world, live and at each hit. Follows --combat unless"
                + " named, and does nothing without it", ArgTypes.STRING);

        private final OptionalArg<String> pressArg = this.withOptionalArg("press",
            "Narrate every ability PRESS to the SERVER LOG — which slot of which bar, which button it"
                + " counted as, what the slot held and what the gates made of it. The facet to reach"
                + " for when a key does nothing, because every way a press can come to nothing is"
                + " deliberately silent", ArgTypes.STRING);

        public Debug() {
            super("debug", "Toggle every ability diagnostic at once, or hold individual ones back");
        }

        @Override
        protected void executeSync(@Nonnull CommandContext context)
        {
            Boolean on = parse(this.onArg.get(context));
            Boolean query = parse(this.queryArg.get(context));
            Boolean engine = parse(this.engineArg.get(context));
            Boolean combat = parse(this.combatArg.get(context));
            Boolean shapes = parse(this.shapesArg.get(context));
            Boolean press = parse(this.pressArg.get(context));

            // Toggle state reads only our own switches; the engine flag has another owner (/hitdetection).
            boolean base = on != null ? on
                : !(QueryDebug.explicit() || CombatMarkerDebug.enabled() || CastTrace.enabled());

            boolean wantQuery = query != null ? query : base;
            boolean wantEngine = engine != null ? engine : base;
            boolean wantCombat = combat != null ? combat : base;
            boolean wantPress = press != null ? press : base;
            // Shapes follow the combat facet: arcs without the log are unreadable.
            boolean wantShapes = shapes != null ? shapes : wantCombat;

            // Engine set separately so --query=false --engine=true is expressible.
            QueryDebug.setEnabled(wantQuery, false);
            QueryDebug.setEngine(wantEngine);
            CombatMarkerDebug.setEnabled(wantCombat);
            CombatMarkerDebug.setShapes(wantShapes);
            CastTrace.setEnabled(wantPress);

            // Report every facet: the engine flag may have been changed by its other owner.
            context.sendMessage(Message.raw("ability debug"
                + " | query " + state(QueryDebug.explicit())
                + " | engine " + state(QueryDebug.following())
                + " | combat " + state(CombatMarkerDebug.enabled())
                + " | shapes " + state(CombatMarkerDebug.shapes())
                + " | press " + state(CastTrace.enabled())
                + (CombatMarkerDebug.enabled() ? " — combat lines go to the SERVER LOG, tagged [combat]" : "")
                + (CastTrace.enabled() ? " — press lines go to the SERVER LOG, tagged cast-trace" : "")));
        }
    }

    /** A switch value, or null when absent or unrecognised (a typo must not read as false). */
    @Nullable
    private static Boolean parse(@Nullable String value)
    {
        if (value == null || value.isEmpty()) return null;

        for (String yes : YES) if (yes.equalsIgnoreCase(value)) return Boolean.TRUE;
        for (String no : NO) if (no.equalsIgnoreCase(value)) return Boolean.FALSE;
        return null;
    }

    private static String state(boolean on) {
        return on ? "ON" : "off";
    }
}
