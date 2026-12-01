package me.antir.abilityframework.builtin.ability.data.values.terms;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerSignal;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.values.Stage;
import me.antir.abilityframework.builtin.ability.data.values.Term;
import me.antir.abilityframework.data.combat.DamageChannel;

import javax.annotation.Nullable;

/**
 * {@code Channel.<Id>}: 1 when the hit a reaction is answering was delivered on that channel or one
 * inheriting from it. {@link CauseTerm} asks what the blow was made of; this asks what delivered it.
 *
 * <pre>
 * { "Require": "Channel.SureHit" }    // a domain's guaranteed offence only (SureHit sits under Technique)
 * { "Require": "!Channel.Weapon" }
 * </pre>
 *
 * <p>0 outside a reaction and for a hit with no channel, so a guard refuses rather than passes.
 */
public final class ChannelTerm implements Term
{
    public static final Binder BINDER = args ->
        args == null || args.isEmpty() ? null : new ChannelTerm(args);

    private final String channelId;

    /** Resolved late and latched only once found, as in {@link CauseTerm}. */
    private int index = DamageChannel.ABSENT;
    private boolean resolved;

    private ChannelTerm(String channelId) {
        this.channelId = channelId;
    }

    @Override
    public Stage getStage() {
        return Stage.TICK;
    }

    @Override
    public float value(AbilityContext context, @Nullable Ref<EntityStore> entityRef)
    {
        MarkerSignal.Signal signal = context.signal();
        if (signal == null || signal.channel == DamageChannel.ABSENT) return 0.0f;

        int wanted = index();
        if (wanted == DamageChannel.ABSENT) return 0.0f;

        return DamageChannel.matches(signal.channel, wanted) ? 1.0f : 0.0f;
    }

    private int index()
    {
        if (this.resolved) return this.index;

        this.index = DamageChannel.getIndex(this.channelId);
        this.resolved = this.index != DamageChannel.ABSENT;
        return this.index;
    }
}
