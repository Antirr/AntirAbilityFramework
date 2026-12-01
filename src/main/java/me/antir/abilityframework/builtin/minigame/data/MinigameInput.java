package me.antir.abilityframework.builtin.minigame.data;

import com.hypixel.hytale.protocol.InteractionType;
import me.antir.abilityframework.builtin.minigame.systems.MinigameInputWatcher;

import javax.annotation.Nullable;

/**
 * The player inputs a timing minigame can ask for — the three ability keys, read straight off the raw
 * {@link com.hypixel.hytale.protocol.packets.interaction.SyncInteractionChains} packet by
 * {@link MinigameInputWatcher} (so a minigame works regardless of what item is held or which loadout
 * bar is active). Each maps 1:1 to an engine {@link InteractionType} and carries a HUD label.
 */
public enum MinigameInput
{
    ABILITY1(InteractionType.Ability1, "Ability 1", "#7fd0ff"),
    ABILITY2(InteractionType.Ability2, "Ability 2", "#ffd27f"),
    ABILITY3(InteractionType.Ability3, "Ability 3", "#c79bff");

    public static final MinigameInput[] VALUES = values();

    private final InteractionType interactionType;
    private final String label;
    private final String color;

    MinigameInput(InteractionType interactionType, String label, String color)
    {
        this.interactionType = interactionType;
        this.label = label;
        this.color = color;
    }

    public InteractionType interactionType() { return interactionType; }

    /** Human label for the HUD prompt, e.g. {@code "Ability 1"}. */
    public String label() { return label; }

    /** A distinct accent colour so each key reads differently on the HUD. */
    public String color() { return color; }

    /** The minigame input for an engine interaction type, or {@code null} if it isn't an ability key. */
    @Nullable
    public static MinigameInput from(InteractionType type)
    {
        for (MinigameInput input : VALUES)
            if (input.interactionType == type) return input;
        return null;
    }
}
