package me.antir.abilityframework.builtin.ability3.core.action.guard;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.FailReason;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Passes while the running stance was REBUILT from a saved record on load rather than raised by
 * a press — the seam that lets a {@code Persistent} channel keep its whole setup in ONE
 * {@code OnStart}.
 *
 * <p>Note that a rebuild does NOT re-run {@code OnStart} at all — it runs {@code OnRestore},
 * which is usually empty — so the common "do not re-announce the stance on login" case needs no
 * guard. This is for the rest of the runner's life: {@code OnTick} and {@code OnEnd} asking
 * whether the stance predates this session.
 *
 * <pre>"OnEnd": [
 *   { "Type": "If", "If": { "Type": "Restored", "Not": true },
 *     "Then": [ { "Type": "GrantExperience", "Amount": 5 } ] }
 * ]</pre>
 *
 * <p>The bit rides the runner ({@code Runner.FLAG_RESTORED}) for its whole life. Anywhere there
 * is no runner at all (a plain cast) it reads false.
 */
public class RestoredGuard implements Action
{
    public static final BuilderCodec<RestoredGuard> CODEC = BuilderCodec.builder(RestoredGuard.class, RestoredGuard::new)
        .append(new KeyedCodec<>("Not", Codec.BOOLEAN), (g, v) -> g.not = v != null && v, g -> g.not)
        .documentation("Invert: pass only on a FRESH raise — the one-shot case (sounds, particles, notifications).").add()
        .build();

    private boolean not;

    public RestoredGuard() {}

    public RestoredGuard(boolean not) {
        this.not = not;
    }

    @Override
    public boolean sideEffectFree() {
        return true;
    }

    @Override
    public void link(LinkContext ctx) {}

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.restored == not) ctx.fail(FailReason.GUARD, "Restored");
    }
}
