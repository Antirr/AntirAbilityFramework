package me.antir.abilityframework.builtin.ability3.api.events;

import com.hypixel.hytale.component.system.EcsEvent;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.data.CastResult;
import me.antir.abilityframework.builtin.ability3.data.FailReason;

import javax.annotation.Nullable;

/**
 * Fired on the caster for every cast ATTEMPT — one that ran and one that did not
 * (cast-lifecycle-refactor step 8). It used to be success-only, with a parallel
 * {@code AbilityFizzleEvent} carrying the failures; those were two names for one moment, and a
 * listener that wanted "what happened when they pressed the button" had to subscribe twice and
 * reconcile the pair itself.
 *
 * <p><b>Check {@link #succeeded()}.</b> A listener that means "a cast happened" — an XP source, a
 * mastery counter, an {@code OnCastOther} door — MUST filter on it, because a failed press is not
 * a cast and must never become a trigger. {@code TriggerDispatch} does this centrally for authored
 * doors so no author can forget; a Java listener has to do it itself.
 *
 * <p>Deliberately not cancellable: by the time it fires the decision is made. To VETO a cast
 * before it runs, listen for {@link AbilityCastRequestEvent} instead.
 */
public class AbilityCastEvent extends EcsEvent
{
    private final AbilityProgram castProgram;
    private final String abilityId;
    private final int moveIndex;
    private final CastResult result;
    private final FailReason reason;
    private final String detail;
    private final Throwable cause;

    /** The success form: a cast that ran. */
    public AbilityCastEvent(AbilityProgram castProgram)
    {
        this(castProgram, castProgram != null ? castProgram.id : "", -1, CastResult.OK, FailReason.NONE, null, null);
    }

    public AbilityCastEvent(@Nullable AbilityProgram castProgram, String abilityId, int moveIndex,
                            CastResult result, FailReason reason, @Nullable String detail, @Nullable Throwable cause)
    {
        this.castProgram = castProgram;
        this.abilityId = abilityId != null ? abilityId : "";
        this.moveIndex = moveIndex;
        this.result = result != null ? result : CastResult.FAILED;
        this.reason = reason != null ? reason : FailReason.UNSPECIFIED;
        this.detail = detail;
        this.cause = cause;
    }

    /** Whether the cast actually ran. The filter every "a cast happened" listener needs. */
    public boolean succeeded() {
        return result == CastResult.OK;
    }

    /**
     * The ability that was cast (the OnCastOther payload; also the ability to skip). Null only
     * when the id itself could not be resolved to a program.
     */
    @Nullable
    public AbilityProgram castProgram() {
        return castProgram;
    }

    /** The ability id, resolvable or not. */
    public String abilityId() {
        return abilityId;
    }

    /** The move involved, or -1 when the funnel rejected before one was selected. */
    public int moveIndex() {
        return moveIndex;
    }

    /** The funnel verdict — what the activator returned to the caller. */
    public CastResult result() {
        return result;
    }

    /** The classified cause of a failure — what a feedback surface should key off. */
    public FailReason reason() {
        return reason;
    }

    /**
     * Free-form context for logs and debug overlays (the failing action's name, the stat that
     * came up short, ...). Never parse it; switch on {@link #reason()} instead.
     */
    @Nullable
    public String detail() {
        return detail;
    }

    /** The exception, when {@link #reason()} is {@link FailReason#ACTION_ERROR}; null otherwise. */
    @Nullable
    public Throwable cause() {
        return cause;
    }

    /** True when this was a thrown action rather than a designed rejection. */
    public boolean isError() {
        return reason == FailReason.ACTION_ERROR;
    }
}
