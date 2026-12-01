package me.antir.abilityframework.builtin.ability.components.runtime.cast;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.builtin.ability.data.standing.PulseRow;
import me.antir.abilityframework.builtin.ability.data.standing.StandingRow;
import me.antir.abilityframework.builtin.ability.data.standing.TaskRow;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Everything an entity has standing: authored work that outlives the cast that started it, worked by
 * {@code StandingSystems}. The persisted counterpart to the cast's clock
 * ({@link me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityCast.Duration}), which
 * is one per lane and dies with the cast.
 *
 * <ul>
 * <li>Two lists because the kinds are addressed differently: a pulse key names one row, a task key
 *     names a queue. Keeping them apart also lets a pulse and a task share an {@code Id}.</li>
 * <li>Tasks keep arrival order; the first row of a key is its head, the only one worked and charged.
 *     Pulse order is meaningless.</li>
 * <li>Nothing standing means no component.</li>
 * </ul>
 */
public final class StandingWork implements Component<EntityStore>
{
    private List<PulseRow> pulses = new ArrayList<>();
    private List<TaskRow> tasks = new ArrayList<>();

    public static ComponentType<EntityStore, StandingWork> getComponentType() {
        return AbilityModule.get().getStandingWorkComponentType();
    }

    public boolean isEmpty() {
        return this.pulses.isEmpty() && this.tasks.isEmpty();
    }

    // ======================== PULSES ========================
    @Nonnull
    public List<PulseRow> pulses() {
        return this.pulses;
    }

    @Nullable
    public PulseRow pulse(@Nullable String key)
    {
        if (key == null) return null;
        for (PulseRow row : this.pulses)
        {
            if (row.key().equals(key)) return row;
        }
        return null;
    }

    /** Adds a pulse, or re-arms the one under this key. */
    public void installPulse(String key, String abilityId, String moveName, int intervalTicks, int level,
                             long tick, boolean delayFirst)
    {
        PulseRow row = pulse(key);
        if (row != null) row.rearm(abilityId, moveName, intervalTicks, level, tick, delayFirst);
        else this.pulses.add(new PulseRow(key, abilityId, moveName, intervalTicks, level, tick, delayFirst));
    }

    public boolean removePulse(@Nullable String key) {
        return this.pulses.remove(pulse(key));
    }

    /** By identity: a beat's body may have reshuffled the list while it ran. */
    public boolean removePulse(@Nullable PulseRow row) {
        return row != null && this.pulses.remove(row);
    }

    // ======================== TASKS ========================
    /** In arrival order. */
    @Nonnull
    public List<TaskRow> tasks() {
        return this.tasks;
    }

    @Nullable
    public TaskRow head(@Nullable String key) {
        return key == null ? null : first(key, false);
    }

    /**
     * The head for a bare task id, whatever ability owns it (for HUDs, terms, commands). Two
     * abilities sharing an id resolve by arrival order.
     */
    @Nullable
    public TaskRow headOfId(@Nullable String id) {
        return id == null || id.isEmpty() ? null : first('#' + id, true);
    }

    /** Rows under a key, head included. */
    public int depth(@Nullable String key) {
        return key == null ? 0 : countOf(key, false);
    }

    /** {@link #depth} by bare task id. */
    public int depthOfId(@Nullable String id) {
        return id == null || id.isEmpty() ? 0 : countOf('#' + id, true);
    }

    /** A whole key, or with {@code suffix} a {@code #Id} ending. */
    private static boolean keyed(StandingRow row, String match, boolean suffix) {
        return suffix ? row.key().endsWith(match) : row.key().equals(match);
    }

    @Nullable
    private TaskRow first(String match, boolean suffix)
    {
        for (TaskRow row : this.tasks)
        {
            if (keyed(row, match, suffix)) return row;
        }
        return null;
    }

    private int countOf(String match, boolean suffix)
    {
        int count = 0;
        for (TaskRow row : this.tasks)
        {
            if (keyed(row, match, suffix)) count++;
        }
        return count;
    }

    public void enqueue(@Nonnull TaskRow row) {
        this.tasks.add(row);
    }

    /** By identity: a body may have reshuffled the list while it ran. */
    public boolean removeTask(@Nullable TaskRow row) {
        return row != null && this.tasks.remove(row);
    }

    /** Removes and returns every row under a key, head first, so a cancel can refund each. */
    @Nonnull
    public List<TaskRow> take(@Nullable String key)
    {
        List<TaskRow> taken = new ArrayList<>();
        if (key == null) return taken;

        for (int i = this.tasks.size() - 1; i >= 0; i--)
        {
            if (!this.tasks.get(i).key().equals(key)) continue;
            taken.add(0, this.tasks.remove(i));
        }
        return taken;
    }

    /** {@link #take} for one row at a queue position. */
    @Nullable
    public TaskRow takeAt(@Nullable String key, int position)
    {
        if (key == null || position < 0) return null;

        int seen = 0;
        for (int i = 0; i < this.tasks.size(); i++)
        {
            if (!this.tasks.get(i).key().equals(key)) continue;
            if (seen++ == position) return this.tasks.remove(i);
        }
        return null;
    }

    // ======================== PERSISTENCE ========================
    /** Drops rows a corrupt document left without a key. */
    private static <T extends StandingRow> List<T> listOf(@Nullable T[] value)
    {
        List<T> list = value != null ? new ArrayList<>(Arrays.asList(value)) : new ArrayList<>();
        list.removeIf(row -> row == null || row.key().isEmpty());
        return list;
    }

    public static final BuilderCodec<StandingWork> CODEC =
        BuilderCodec.builder(StandingWork.class, StandingWork::new)
            .append(new KeyedCodec<>("Pulses", new ArrayCodec<>(PulseRow.CODEC, PulseRow[]::new)),
                (w, v) -> w.pulses = listOf(v), w -> w.pulses.toArray(PulseRow.EMPTY_ARRAY))
            .documentation("Repeating work: each row beats on its interval until stopped.").add()
            .append(new KeyedCodec<>("Tasks", new ArrayCodec<>(TaskRow.CODEC, TaskRow[]::new)),
                (w, v) -> w.tasks = listOf(v), w -> w.tasks.toArray(TaskRow.EMPTY_ARRAY))
            .documentation("Work in progress, in arrival order; the first row of each key is the one being worked.").add()
            .build();

    @Override
    public Component<EntityStore> clone()
    {
        StandingWork copy = new StandingWork();
        for (PulseRow row : this.pulses) copy.pulses.add(row.copy());
        for (TaskRow row : this.tasks) copy.tasks.add(row.copy());
        return copy;
    }
}
