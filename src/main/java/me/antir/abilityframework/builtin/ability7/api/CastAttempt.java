package me.antir.abilityframework.builtin.ability7.api;

import com.hypixel.hytale.component.system.CancellableEcsEvent;
import me.antir.abilityframework.builtin.ability7.runtime.Casts;

/**
 * A press that passed {@link Casts#canCast} and is about to start: the one place a host mod steps in
 * before a cast goes through, as an ordered pipeline of its own systems instead of a hook list here.
 *
 * <p>It is an ECS entity event on the caster. A host registers an
 * {@code EntityEventSystem<EntityStore, CastAttempt>}; its {@code Query} picks the casters it answers for
 * (only those wearing its mode's tag component, say, so a mode's rules run only while the mode is on, with
 * no branch on the mode inside), and {@code SystemDependency} orders it among the others. Any of them may
 * {@link #refuse}; the press then fails like any other server refusal, nothing spent and nothing started.
 *
 * <p>Fired only for real presses, never for the binder's or a HUD's {@code canCast} probes, so a refusal
 * here is seen at the press (a gate round trip falls through, a predicted key is denied by the server).
 * Nothing is fired, and nothing allocated beyond the event, when no system listens.
 *
 * <p>It is invoked on the accessor the press was given. A press from inside a system tick must pass that
 * system's command buffer, not the store: a raw store fails as soon as a listener queues a write.
 */
public final class CastAttempt extends CancellableEcsEvent
{
    private final String abilityId;
    private final int abilityIndex;
    private final String move;
    private final int moveIndex;
    private final long labelMask;
    private final int driver;
    private Casts.Refusal refusal = Casts.Refusal.BLOCKED;

    public CastAttempt(String abilityId, int abilityIndex, String move, int moveIndex, long labelMask, int driver)
    {
        this.abilityId = abilityId;
        this.abilityIndex = abilityIndex;
        this.move = move;
        this.moveIndex = moveIndex;
        this.labelMask = labelMask;
        this.driver = driver;
    }

    public String abilityId() {
        return abilityId;
    }

    public int abilityIndex() {
        return abilityIndex;
    }

    public String move() {
        return move;
    }

    public int moveIndex() {
        return moveIndex;
    }

    /** The ability's labels as a mask, parents included ({@code Symbols.exactMask} builds a filter for it). */
    public long labelMask() {
        return labelMask;
    }

    /** {@code CastState.DRIVER_SHELL} (a key) or {@code DRIVER_SERVER} (an NPC, a command, a trigger). */
    public int driver() {
        return driver;
    }

    /** Stops the cast; the press reports {@code refusal} (default {@code BLOCKED}). */
    public void refuse(Casts.Refusal refusal)
    {
        this.refusal = refusal;
        setCancelled(true);
    }

    public Casts.Refusal refusal() {
        return refusal;
    }
}
