package me.antir.abilityframework.builtin.ability3.core.unlock.requirement;

import me.antir.abilityframework.builtin.ability3.data.asset.AbilityAsset;

/**
 * Shared wording helpers for {@code describe()}. A requirement names things by asset id, which is
 * not what a player should be shown — "Cursed_Energy_Reinforcement" is a filename, "Cursed Energy
 * Reinforcement" is the ability.
 */
final class RequirementText
{
    private RequirementText() {}

    /** The ability's authored display name, falling back to a readable form of its id. */
    static String abilityName(String abilityId)
    {
        if (abilityId == null || abilityId.isEmpty()) return "";

        AbilityAsset asset = AbilityAsset.getAssetMap().getAsset(abilityId);
        if (asset != null && asset.getDisplayName() != null && !asset.getDisplayName().isEmpty())
            return asset.getDisplayName();

        return abilityId.replace('_', ' ');
    }
}
