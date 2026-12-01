package me.antir.abilityframework.builtin.ability.data.values.terms;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.values.Stage;
import me.antir.abilityframework.builtin.ability.data.values.Term;
import me.antir.abilityframework.data.combat.DamageProfile;
import me.antir.abilityframework.data.combat.DamageChannel;

import javax.annotation.Nullable;

/**
 * {@code Strength.[Target.]<Channel>}: how hard the subject hits on a {@code DamageChannel}, i.e. the
 * same total (every declared contribution) a hit on that channel is worth. Lets an ability reason
 * about a channelled blow's weight without naming the attributes behind it.
 *
 * <pre>
 * "ThroughEntities": "Strength.Unarmed * @cardMult &gt;= @punchThrough"
 * </pre>
 *
 * <ul>
 * <li>{@link Stage#TICK}: stances can change mid-cast.</li>
 * <li>An unknown channel reads 0, indistinguishable from no strength.</li>
 * </ul>
 */
public final class ChannelStrengthTerm implements Term
{
    private static final String TARGET_PREFIX = "Target.";

    public static final Term.Binder BINDER = ChannelStrengthTerm::bind;

    private final boolean readTarget;
    private final String channelId;

    /** Resolved on first use, not at bind: the channel store loads after abilities link. */
    private int channelIndex = DamageChannel.ABSENT;
    private boolean resolved;

    private ChannelStrengthTerm(boolean readTarget, String channelId)
    {
        this.readTarget = readTarget;
        this.channelId = channelId;
    }

    @Nullable
    private static Term bind(String args)
    {
        if (args == null || args.isEmpty()) return null;

        boolean readTarget = args.startsWith(TARGET_PREFIX);
        String id = readTarget ? args.substring(TARGET_PREFIX.length()) : args;
        return id.isEmpty() ? null : new ChannelStrengthTerm(readTarget, id);
    }

    @Override
    public Stage getStage() {
        return Stage.TICK;
    }

    @Override
    public float value(AbilityContext context, @Nullable Ref<EntityStore> entityRef)
    {
        if (!resolved)
        {
            channelIndex = DamageChannel.getIndex(channelId);
            resolved = true;
        }
        if (channelIndex == DamageChannel.ABSENT) return 0.0f;

        Ref<EntityStore> subject = readTarget
            ? (entityRef != null && entityRef.isValid() ? entityRef : null)
            : context.getCasterRef();
        ComponentAccessor<EntityStore> accessor = context.getStore();
        if (subject == null || !subject.isValid() || accessor == null) return 0.0f;

        return DamageProfile.strengthTotal(accessor, subject, channelIndex);
    }
}
