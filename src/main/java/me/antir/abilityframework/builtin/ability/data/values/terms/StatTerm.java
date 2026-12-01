package me.antir.abilityframework.builtin.ability.data.values.terms;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatValue;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.values.Stage;
import me.antir.abilityframework.builtin.ability.data.values.Term;
import me.antir.abilityframework.util.EntityStatsUtil;

import javax.annotation.Nullable;

/**
 * Reads an engine entity stat. The name binds once at link to an index. Same grammar as
 * {@link AttributeTerm}.
 *
 * <pre>
 *   Stat.Strength                the caster's current value       Stage.CAST
 *   Stat.Max.Health              its ceiling                      Stage.CAST
 *   Stat.Min.Health              its floor                        Stage.CAST
 *   Stat.Percent.Health          fraction of the range, 0..1      Stage.CAST
 *   Stat.Target.Toughness        the victim's current value       Stage.TARGET
 *   Stat.Target.Percent.Health   the victim's fraction, 0..1      Stage.TARGET
 * </pre>
 *
 * <p>Stats are live, so never baked. The caster form is {@link Stage#CAST} (resolved once per tick
 * and shared across victims); the target form is {@link Stage#TARGET}. Hence the stage lives on the
 * bound instance, not the registration.
 */
public final class StatTerm implements Term
{
    private static final String TARGET_PREFIX = "Target.";

    private static final byte READ_VALUE = 0;
    private static final byte READ_MIN = 1;
    private static final byte READ_MAX = 2;
    private static final byte READ_PERCENT = 3;

    /** Authored prefix per reader, indexed by the constants above; tried in this order. */
    private static final String[] PREFIXES = { "", "Min.", "Max.", "Percent." };

    public static final Binder BINDER = StatTerm::bind;

    private final int statIndex;
    private final boolean readTarget;
    private final byte reader;
    private final Stage stage;

    private StatTerm(int statIndex, boolean readTarget, byte reader)
    {
        this.statIndex = statIndex;
        this.readTarget = readTarget;
        this.reader = reader;
        this.stage = readTarget ? Stage.TARGET : Stage.CAST;
    }

    /** Null (a link error) for a stat no asset declares. */
    @Nullable
    private static Term bind(String args)
    {
        boolean readTarget = args.startsWith(TARGET_PREFIX);
        String rest = readTarget ? args.substring(TARGET_PREFIX.length()) : args;

        byte reader = READ_VALUE;
        for (byte prefix = READ_MIN; prefix < PREFIXES.length; prefix++)
        {
            if (!rest.startsWith(PREFIXES[prefix])) continue;
            reader = prefix;
            rest = rest.substring(PREFIXES[prefix].length());
            break;
        }
        if (rest.isEmpty()) return null;

        int statIndex = EntityStatsUtil.getStatIndex(rest);
        return statIndex == Integer.MIN_VALUE ? null : new StatTerm(statIndex, readTarget, reader);
    }

    @Override
    public Stage getStage() {
        return this.stage;
    }

    @Override
    public float value(AbilityContext context, @Nullable Ref<EntityStore> entityRef)
    {
        Ref<EntityStore> subject = Term.subject(context, this.readTarget, entityRef);
        if (!subject.isValid()) return 0.0f;

        EntityStatValue value = EntityStatsUtil.getStatFor(subject, context.getStore(), this.statIndex);
        if (value == null) return 0.0f;

        switch (this.reader)
        {
            case READ_MIN:
                return value.getMin();
            case READ_MAX:
                return value.getMax();
            case READ_PERCENT:
                // The engine answers 0 for a zero-width stat (min == max); vanilla Mana is one.
                return value.asPercentage();
            default:
                return value.get();
        }
    }
}
