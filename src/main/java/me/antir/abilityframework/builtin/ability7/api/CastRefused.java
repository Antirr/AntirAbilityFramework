package me.antir.abilityframework.builtin.ability7.api;

import com.hypixel.hytale.component.system.EcsEvent;
import com.hypixel.hytale.protocol.InteractionType;
import me.antir.abilityframework.builtin.ability7.runtime.Casts;

/**
 * A player's key press that did not start a cast: the move was cooling, unaffordable, disabled or blocked.
 * Raised on the caster so a host can answer the press it saw go nowhere (a tile flash, a sound, a line of
 * text), which nothing else reports: a refused key runs the shell's denied chain, which animates nothing.
 *
 * <p>Fired for key presses only, never for the binder's or a HUD's {@code canCast} probes, nor for a server
 * press (an NPC, a command, a trigger). A press refused because a lane is busy is not one: the cast it would
 * have interrupted is the answer the player is already looking at.
 */
public final class CastRefused extends EcsEvent
{
    private final String abilityId;
    private final String move;
    private final int moveIndex;
    private final Casts.Refusal refusal;
    private final InteractionType key;

    public CastRefused(String abilityId, String move, int moveIndex, Casts.Refusal refusal, InteractionType key)
    {
        this.abilityId = abilityId;
        this.move = move;
        this.moveIndex = moveIndex;
        this.refusal = refusal;
        this.key = key;
    }

    public String abilityId() {
        return abilityId;
    }

    public String move() {
        return move;
    }

    public int moveIndex() {
        return moveIndex;
    }

    public Casts.Refusal refusal() {
        return refusal;
    }

    /** The key that was pressed. */
    public InteractionType key() {
        return key;
    }
}
