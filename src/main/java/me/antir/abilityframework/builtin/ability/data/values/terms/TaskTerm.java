package me.antir.abilityframework.builtin.ability.data.values.terms;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.StandingWork;
import me.antir.abilityframework.builtin.ability.data.standing.TaskRow;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.values.Stage;
import me.antir.abilityframework.builtin.ability.data.values.Term;

import javax.annotation.Nullable;

/**
 * {@code Task.<Id>.<Reading>}: what the caster's standing {@code Task} queue is doing.
 *
 * <pre>
 * "Task.Construction.Busy"        1 while the head row has started
 * "Task.Construction.Progress"    head progress, 0..1
 * "Task.Construction.Remaining"   seconds left on the head
 * "Task.Construction.Elapsed"     seconds done
 * "Task.Construction.Seconds"     the head's quoted duration
 * "Task.Construction.Depth"       rows queued, head included
 * </pre>
 *
 * <ul>
 * <li>Matches the id half of the stored {@code abilityId#Id} key, so outside readers need not know
 *     the owning ability; arrival order settles collisions.</li>
 * <li>{@link Stage#TICK}: the queue moves while a cast is parked.</li>
 * </ul>
 */
public final class TaskTerm implements Term
{
    private static final int BUSY = 0;
    private static final int PROGRESS = 1;
    private static final int REMAINING = 2;
    private static final int ELAPSED = 3;
    private static final int SECONDS = 4;
    private static final int DEPTH = 5;

    public static final Binder BINDER = TaskTerm::bind;

    private final String id;
    private final int reading;

    private TaskTerm(String id, int reading)
    {
        this.id = id;
        this.reading = reading;
    }

    @Nullable
    private static Term bind(String args)
    {
        if (args == null || args.isEmpty()) return null;

        int dot = args.lastIndexOf('.');
        // A reading is required; there is no sensible default.
        if (dot <= 0 || dot == args.length() - 1) return null;

        String id = args.substring(0, dot);
        int reading = switch (args.substring(dot + 1))
        {
            case "Busy" -> BUSY;
            case "Progress" -> PROGRESS;
            case "Remaining" -> REMAINING;
            case "Elapsed" -> ELAPSED;
            case "Seconds" -> SECONDS;
            case "Depth" -> DEPTH;
            // Null: a link error, rather than a misspelling that reads 0 forever.
            default -> -1;
        };
        return reading < 0 ? null : new TaskTerm(id, reading);
    }

    @Override
    public Stage getStage() {
        return Stage.TICK;
    }

    @Override
    public float value(AbilityContext context, @Nullable Ref<EntityStore> entityRef)
    {
        Ref<EntityStore> caster = context.getCasterRef();
        StandingWork work = context.getComponent(caster, StandingWork.getComponentType());
        if (work == null) return 0.0f;

        if (this.reading == DEPTH) return work.depthOfId(this.id);

        TaskRow head = work.headOfId(this.id);
        if (head == null) return 0.0f;

        return switch (this.reading)
        {
            // Queued but not begun is not busy, or a gate would refuse the press that fills the queue.
            case BUSY -> head.started() ? 1.0f : 0.0f;
            case PROGRESS -> head.progress();
            case REMAINING -> head.remaining();
            case ELAPSED -> head.elapsed();
            case SECONDS -> head.seconds();
            default -> 0.0f;
        };
    }
}
