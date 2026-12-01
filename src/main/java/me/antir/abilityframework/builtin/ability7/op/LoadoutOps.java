package me.antir.abilityframework.builtin.ability7.op;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.runtime.Op;

/**
 * {@code { "CycleBar": "Next" }}, {@code "Prev"}, or a bar number (1 = the first): switches the caster's active loadout
 * bar, so the slot keys press that bar's slots and only its abilities bind keys (the config's {@code Bars}).
 */
public final class LoadoutOps
{
    private LoadoutOps() {}

    public static final class CycleBarSpec implements OpSpec
    {
        public static final BuilderCodec<CycleBarSpec> CODEC = BuilderCodec.builder(CycleBarSpec.class, CycleBarSpec::new)
            .append(new KeyedCodec<>("To", Codec.STRING), (s, v) -> s.to = v, s -> s.to).add()
            .build();

        String to = "Next";

        @Override
        public Op link(Linker l)
        {
            int delta = 0, absolute = -1;
            if ("Next".equalsIgnoreCase(to)) delta = 1;
            else if ("Prev".equalsIgnoreCase(to)) delta = -1;
            else
            {
                try
                {
                    absolute = Integer.parseInt(to) - 1;
                }
                catch (NumberFormatException e)
                {
                    l.error("CycleBar is Next, Prev or a bar number (got \"" + to + "\")");
                }
            }
            int step = delta, bar = absolute;
            return ctx ->
            {
                if (ctx.caster == null) return true;
                AbilitySet set = ctx.access.getComponent(ctx.caster, Ability7.abilitySetType());
                if (set != null) set.setBar(bar >= 0 ? bar : set.bar() + step);
                return true;
            };
        }
    }
}
