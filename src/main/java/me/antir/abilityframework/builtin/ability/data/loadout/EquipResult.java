package me.antir.abilityframework.builtin.ability.data.loadout;

import javax.annotation.Nullable;

/** The outcome of an equip, with the one player-facing wording for each refusal. */
public enum EquipResult
{
    OK,
    NO_BAR,
    /** The slot index is outside the bar, or the bar is full and no slot was named. */
    BAD_SLOT,
    NOT_LEARNED,
    NOT_ACCEPTED,
    DUPLICATE;

    public boolean isOk() {
        return this == OK;
    }

    public String describe(String abilityId, @Nullable String barName)
    {
        String bar = barName != null && !barName.isEmpty() ? "'" + barName + "'" : "that bar";
        return switch (this)
        {
            case OK -> "Equipped " + abilityId + ".";
            case NO_BAR -> "No bar called " + bar + ".";
            case BAD_SLOT -> "That slot is outside " + bar + ", or " + bar + " is full.";
            case NOT_LEARNED -> "You have not learned " + abilityId + ".";
            case NOT_ACCEPTED -> bar + " does not accept " + abilityId + "'s tags.";
            case DUPLICATE -> abilityId + " is already in " + bar + ", which allows it only once.";
        };
    }
}
