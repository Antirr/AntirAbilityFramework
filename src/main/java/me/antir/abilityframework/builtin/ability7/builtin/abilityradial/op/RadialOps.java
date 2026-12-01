package me.antir.abilityframework.builtin.ability7.builtin.abilityradial.op;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.map.MapCodec;
import com.hypixel.hytale.logger.HytaleLogger;
import me.antir.abilityframework.builtin.ability7.builtin.abilityradial.data.ModeRadial;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.compile.ModeTable;
import me.antir.abilityframework.builtin.ability7.op.OpSpec;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import me.antir.abilityframework.builtin.ability7.runtime.Op;
import me.antir.abilityframework.builtin.radial.RadialContext;
import me.antir.abilityframework.builtin.radial.RadialRegistry;

import java.util.HashMap;
import java.util.Map;

/**
 * Ops that put a wheel up for the caster: any registered radial ({@code OpenRadial}), and the casting
 * ability's own modes and toggles ({@code OpenModeRadial}, {@code OpenToggleRadial}). Each carries on
 * whether or not a wheel opened (an NPC caster, an all-locked wheel); none of them is a guard.
 *
 * <p>They open on the committed store, not the hook's accessor: the wheel only reads, and its picks
 * arrive later as UI events, outside any tick.
 */
public final class RadialOps
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();
    private static final MapCodec<String, Map<String, String>> LABELS = new MapCodec<>(Codec.STRING, HashMap::new, false);

    private RadialOps() {}

    // ======================== OpenRadial ========================
    /**
     * {@code { "OpenRadial": "A7Loadout" }} or
     * {@code { "OpenRadial": { "Radial": "A7Summons", "Arg": "...", "Title": "...", "Input": "Ability1" } }}:
     * opens a wheel registered in {@link RadialRegistry}. {@code Arg} defaults to the casting ability's
     * id; {@code Input} is the key a pick presses, for wheels whose slices press a move.
     *
     * <p>Only the name's presence is checked when linking: a host mod's radials may register after
     * the ability compiles, so an unknown name is reported when the wheel opens.
     */
    public static final class OpenRadialSpec implements OpSpec
    {
        public static final BuilderCodec<OpenRadialSpec> CODEC = BuilderCodec.builder(OpenRadialSpec.class, OpenRadialSpec::new)
            .append(new KeyedCodec<>("Radial", Codec.STRING), (s, v) -> s.radial = v, s -> s.radial).add()
            .append(new KeyedCodec<>("Arg", Codec.STRING), (s, v) -> s.arg = v, s -> s.arg).add()
            .append(new KeyedCodec<>("Title", Codec.STRING), (s, v) -> s.title = v, s -> s.title).add()
            .append(new KeyedCodec<>("Input", Codec.STRING), (s, v) -> s.input = v, s -> s.input).add()
            .build();

        String radial, arg, title, input;

        @Override
        public Op link(Linker l)
        {
            String name = l.text(radial);
            if (name == null || name.isEmpty())
            {
                l.error("OpenRadial needs a Radial name");
                return ctx -> true;
            }
            String a = l.text(arg), t = l.text(title), i = l.text(input);
            return ctx ->
            {
                if (!caster(ctx)) return true;
                if (!RadialRegistry.exists(name))
                {
                    LOGGER.atWarning().log("[ability7] no radial registered as '%s' (have: %s)", name, RadialRegistry.ids());
                    return true;
                }
                String subject = a != null && !a.isEmpty() ? a : ctx.ability != null ? ctx.ability.id : "";
                RadialRegistry.open(new RadialContext(ctx.caster, ctx.store), name, subject, t != null ? t : "", i != null ? i : "");
                return true;
            };
        }
    }

    // ======================== OpenModeRadial ========================
    /**
     * {@code { "OpenModeRadial": "Reverse Technique" }} (the title) or
     * {@code { "OpenModeRadial": { "Title": "...", "Labels": { "Technique": "Techniques" }, "Toggles": true, "Announce": true } }}:
     * the casting ability's modes as a wheel; a pick chooses that mode. With {@code Toggles} (default)
     * each mode's toggles fan out of its slice on hover. {@code Announce} (default) notifies a pick as
     * the {@code Mode} op does.
     */
    public static final class OpenModeRadialSpec implements OpSpec
    {
        public static final BuilderCodec<OpenModeRadialSpec> CODEC = BuilderCodec.builder(OpenModeRadialSpec.class, OpenModeRadialSpec::new)
            .append(new KeyedCodec<>("Title", Codec.STRING), (s, v) -> s.title = v, s -> s.title).add()
            .append(new KeyedCodec<>("Labels", LABELS), (s, v) -> s.labels = v, s -> s.labels).add()
            .append(new KeyedCodec<>("Toggles", Codec.BOOLEAN), (s, v) -> s.toggles = v, s -> s.toggles).add()
            .append(new KeyedCodec<>("Announce", Codec.BOOLEAN), (s, v) -> s.announce = v, s -> s.announce).add()
            .build();

        String title;
        Map<String, String> labels;
        Boolean toggles, announce;

        @Override
        public Op link(Linker l)
        {
            if (!hasModes(l)) return ctx -> true;
            String t = l.text(title);
            Map<String, String> names = labels != null ? Map.copyOf(labels) : Map.of();
            boolean fan = !Boolean.FALSE.equals(toggles), show = !Boolean.FALSE.equals(announce);
            return ctx ->
            {
                if (caster(ctx) && ctx.ability != null) ModeRadial.openModes(ctx.store, ctx.caster, ctx.ability.id, t, names, fan, show);
                return true;
            };
        }
    }

    // ======================== OpenToggleRadial ========================
    /**
     * {@code { "OpenToggleRadial": "Healing" }} (the mode) or
     * {@code { "OpenToggleRadial": { "Mode": "Healing", "Title": "...", "Labels": { ... } } }}: one mode's
     * toggles as a flat wheel that stays up while they are flipped. No {@code Mode}: the mode in force
     * when it opens.
     */
    public static final class OpenToggleRadialSpec implements OpSpec
    {
        public static final BuilderCodec<OpenToggleRadialSpec> CODEC = BuilderCodec.builder(OpenToggleRadialSpec.class, OpenToggleRadialSpec::new)
            .append(new KeyedCodec<>("Mode", Codec.STRING), (s, v) -> s.mode = v, s -> s.mode).add()
            .append(new KeyedCodec<>("Title", Codec.STRING), (s, v) -> s.title = v, s -> s.title).add()
            .append(new KeyedCodec<>("Labels", LABELS), (s, v) -> s.labels = v, s -> s.labels).add()
            .build();

        String mode, title;
        Map<String, String> labels;

        @Override
        public Op link(Linker l)
        {
            if (!hasModes(l)) return ctx -> true;
            String m = l.text(mode), t = l.text(title);
            ModeTable table = l.modes();
            if (m != null && table.modeIndex(m) < 0) l.error("unknown mode '" + m + "'");
            Map<String, String> names = labels != null ? Map.copyOf(labels) : Map.of();
            return ctx ->
            {
                if (caster(ctx) && ctx.ability != null) ModeRadial.openToggles(ctx.store, ctx.caster, ctx.ability.id, m, t, names);
                return true;
            };
        }
    }

    // ======================== helpers ========================
    private static boolean hasModes(Linker l)
    {
        if (l.modes() != null) return true;
        l.error("this ability declares no Modes");
        return false;
    }

    /** A live caster to show it to; whether it is a player is the page's question. */
    private static boolean caster(EffectContext ctx) {
        return ctx.caster != null && ctx.caster.isValid();
    }
}
