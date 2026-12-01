package me.antir.abilityframework.builtin.ability7.op;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.compile.Tokens;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.runtime.Decks;
import me.antir.abilityframework.builtin.ability7.runtime.Op;

/** Ops on the running ability's decks and press patterns. */
public final class DeckOps
{
    private DeckOps() {}

    // ======================== Press ========================
    /**
     * {@code { "Press": "P" }}: leaves a token in the running ability's press history, as a press of a move
     * with that {@code Token} would, so a pattern can name something that is not a key (a parry: {@code P L}).
     * The key is rebound, so a special the token completes is offered at once.
     */
    public static final class PressSpec implements OpSpec
    {
        public static final BuilderCodec<PressSpec> CODEC = BuilderCodec.builder(PressSpec.class, PressSpec::new)
            .append(new KeyedCodec<>("Token", Codec.STRING), (s, v) -> s.token = v, s -> s.token).add()
            .build();

        String token;

        @Override
        public Op link(Linker l)
        {
            byte t = Tokens.of(token);
            if (t == Tokens.NONE || Tokens.isCombo(t)) l.error("Press leaves one of L, H, L^, H^, LB, HB, P");
            return ctx ->
            {
                if (ctx.instance == null || ctx.owned != null) return true;
                Decks.press(ctx.instance, t, ctx.now, ctx.tps);
                if (ctx.set != null) ctx.set.markDirty(AbilitySet.DIRTY_BIND);
                return true;
            };
        }
    }
}
