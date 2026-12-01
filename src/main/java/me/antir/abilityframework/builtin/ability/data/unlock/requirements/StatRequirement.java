package me.antir.abilityframework.builtin.ability.data.unlock.requirements;

import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatValue;
import com.hypixel.hytale.server.core.modules.entitystats.asset.EntityStatType;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.unlock.IRequirement;
import me.antir.abilityframework.builtin.ability.data.unlock.RequirementContext;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Met when an engine stat is inside a band:
 *
 * <pre>{@code
 * { "Stat": { "Stat": "Health", "Below": 20 } }
 * { "Stat": { "Stat": "CursedEnergy", "AtLeast": 100 } }
 * }</pre>
 *
 * <ul>
 * <li>{@code AtLeast} is inclusive, {@code Below} exclusive.</li>
 * <li>Polled: nothing signals stat changes, so gated things join the slow sweep.</li>
 * <li>The stat index is resolved per test and cached once found (stat assets are not indexed when
 *     abilities compile); an unknown id never opens.</li>
 * </ul>
 */
public final class StatRequirement extends BandRequirement
{
    private StatRequirement(String statId, @Nullable Float atLeast, @Nullable Float below)
    {
        super("Stat", statId, atLeast, below);
    }

    @Nullable
    public static IRequirement compile(@Nullable BsonValue body, AbilityCompile out)
    {
        return compile(body, out, "Stat", "names no stat; write \"Stat\": { \"Stat\": \"Health\", \"Below\": 20 }",
            StatRequirement::new);
    }

    /** getIndex answers Integer.MIN_VALUE for an unknown id; nothing is cached until it resolves. */
    @Override
    protected int lookup() {
        return EntityStatType.getAssetMap().getIndex(this.id);
    }

    @Override
    protected boolean isMet(RequirementContext ctx, int index)
    {
        EntityStatMap stats = ctx.component(EntityStatMap.getComponentType());
        EntityStatValue value = stats != null ? stats.get(index) : null;
        return value != null && inBand(value.get());
    }
}
