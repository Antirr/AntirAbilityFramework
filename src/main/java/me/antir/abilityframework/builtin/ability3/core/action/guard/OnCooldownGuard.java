package me.antir.abilityframework.builtin.ability3.core.action.guard;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.component.book.AbilityBooks;
import me.antir.abilityframework.builtin.ability3.core.action.Action;
import me.antir.abilityframework.builtin.ability3.data.AbilityContext;
import me.antir.abilityframework.builtin.ability3.data.FailReason;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Passes while something is still on cooldown — the has-work test for anything that exists to make
 * cooldowns come back sooner.
 *
 * <p>{@code ModifyCooldown} will happily shave time off timers that are already at zero, which is
 * harmless but indistinguishable from doing something. Inside a {@code Selector} that difference is
 * the whole game: without this guard a "speed my techniques up" option would claim every tick
 * forever and starve everything below it on the ladder.
 *
 * <p>With no {@code Ability} it asks about every slot EXCEPT the one currently running, matching what
 * {@code ModifyCooldown} adjusts by default — so the guard and the work always agree on scope.
 *
 * <pre>{ "Type": "OnCooldown" }
 * { "Type": "OnCooldown", "Ability": "Void_Burst" }</pre>
 */
public class OnCooldownGuard implements Action
{
    public static final BuilderCodec<OnCooldownGuard> CODEC = BuilderCodec.builder(OnCooldownGuard.class, OnCooldownGuard::new)
        .append(new KeyedCodec<>("Ability", Codec.STRING), (g, v) -> g.ability = v != null ? v : "", g -> g.ability)
        .documentation("Ability id to test; omit for any slot except the running one.").add()
        .append(new KeyedCodec<>("Not", Codec.BOOLEAN), (g, v) -> g.not = v != null && v, g -> g.not)
        .documentation("Invert: pass only when nothing is on cooldown.").add()
        .build();

    private String ability = "";
    private boolean not;

    @Override
    public boolean sideEffectFree() {
        return true;
    }

    @Override
    public void link(LinkContext ctx) {}

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.caster == null || !ctx.caster.isValid())
        {
            ctx.fail(FailReason.GUARD, "OnCooldown");
            return;
        }

        if (isCooling(ctx) == not) ctx.fail(FailReason.GUARD, "OnCooldown");
    }

    private boolean isCooling(AbilityContext ctx)
    {
        long now = ctx.store.getExternalData().getWorld().getTick();

        if (!ability.isEmpty())
            return AbilityBooks.knows(ctx.commandBuffer, ctx.caster, ability) && cooling(ctx, ability, now);

        // Skipping the running ability matters: RCT is itself on cooldown while it channels, so
        // counting it would make this guard trivially true and the option permanently "busy".
        int count = AbilityBooks.slotCount(ctx.commandBuffer, ctx.caster);
        for (int slot = 0; slot < count; slot++)
        {
            if (slot == ctx.slot) continue;
            String id = AbilityBooks.abilityId(ctx.commandBuffer, ctx.caster, slot);
            if (id != null && cooling(ctx, id, now)) return true;
        }
        return false;
    }

    /**
     * Both pools, because {@code ModifyCooldown} shifts both — a guard that only saw ability-level
     * timers would stand the option down while every MOVE cooldown was still running, which is
     * exactly the state a multi-move kit spends most of its time in.
     */
    private static boolean cooling(AbilityContext ctx, String abilityId, long now)
    {
        return AbilityBooks.remaining(ctx.commandBuffer, ctx.caster, abilityId, now) > 0L
            || AbilityBooks.anyMoveCooling(ctx.commandBuffer, ctx.caster, abilityId, now);
    }
}
