package me.antir.abilityframework.builtin.ability3.api.events.runner;

import com.hypixel.hytale.component.system.EcsEvent;

/**
 * Fires a buffered press (moves-runners-dispatch design 5.3): the blocking runner ended,
 * so the press a Queue matrix cell rejected re-enters the normal doors at the sync
 * point. Carries the buffered parameters read at end time; the re-dispatch runs the FULL
 * gate again — a press that is still blocked (or now unaffordable) simply drops.
 */
public class QueuedPressEvent extends EcsEvent
{
    private final String abilityId;
    /** Encoded moveRef: authored move index, or negative for the ability timeline. */
    private final int moveRef;
    private final int pressOrdinal;
    private final float chargeSeconds;
    private final boolean forced;

    public QueuedPressEvent(String abilityId, int moveRef, int pressOrdinal, float chargeSeconds, boolean forced)
    {
        this.abilityId = abilityId;
        this.moveRef = moveRef;
        this.pressOrdinal = pressOrdinal;
        this.chargeSeconds = chargeSeconds;
        this.forced = forced;
    }

    public String abilityId() {
        return abilityId;
    }

    public int moveRef() {
        return moveRef;
    }

    public int pressOrdinal() {
        return pressOrdinal;
    }

    public float chargeSeconds() {
        return chargeSeconds;
    }

    public boolean forced() {
        return forced;
    }
}
