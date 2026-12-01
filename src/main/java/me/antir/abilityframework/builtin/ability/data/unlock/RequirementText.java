package me.antir.abilityframework.builtin.ability.data.unlock;

import me.antir.abilityframework.builtin.ability.data.asset.AbilityAsset;

import javax.annotation.Nullable;
import me.antir.abilityframework.builtin.ability.data.registry.DefinitionsRegistry;

/**
 * Wording helpers for {@link IRequirement#describe}: asset ids to player-facing names. Safe at compile
 * because names come from the asset maps, which are fully loaded before anything compiles.
 */
public final class RequirementText
{
    private RequirementText() {}

    /** The ability's authored display name, falling back to a readable form of its id. */
    public static String abilityName(@Nullable String abilityId)
    {
        if (abilityId == null || abilityId.isEmpty()) return "";

        AbilityAsset asset = DefinitionsRegistry.ABILITIES.definitionOf(abilityId);
        if (asset != null)
        {
            String display = asset.getDisplayName();
            if (display != null && !display.isEmpty()) return display;
        }
        return pretty(abilityId);
    }

    /** An asset id as prose (underscores to spaces). */
    public static String pretty(@Nullable String id) {
        return id == null || id.isEmpty() ? "" : id.replace('_', ' ');
    }
}
