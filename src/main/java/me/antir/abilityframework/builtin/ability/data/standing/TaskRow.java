package me.antir.abilityframework.builtin.ability.data.standing;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.array.ArrayCodec;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.keys.DataKey;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A standing row with an end: queued per key (only the head is worked and charged), accumulating
 * seconds until it completes once. See {@link StandingRow} for what it shares with a pulse.
 *
 * <ul>
 * <li>The carry: notes and data values the starting cast worked out are snapshotted by name and
 *     restored into each later body's context, so {@code $Name} reads what it read at the press and a
 *     refund returns what was really paid.</li>
 * <li>Time is in seconds, never ticks, because rows persist across relogs.</li>
 * </ul>
 */
public final class TaskRow extends StandingRow
{
    public static final TaskRow[] EMPTY_ARRAY = new TaskRow[0];

    private static final String[] NO_NAMES = new String[0];
    private static final float[] NO_VALUES = new float[0];

    public static final BuilderCodec<TaskRow> CODEC = BuilderCodec.builder(TaskRow.class, TaskRow::new, BASE_CODEC)
        .append(new KeyedCodec<>("Seconds", Codec.FLOAT), (r, v) -> r.seconds = v != null ? v : 0f, r -> r.seconds)
        .documentation("How long the work takes in total.").add()
        .append(new KeyedCodec<>("Elapsed", Codec.FLOAT), (r, v) -> r.elapsed = v != null ? v : 0f, r -> r.elapsed)
        .documentation("How much of it has been done.").add()
        .append(new KeyedCodec<>("Started", Codec.BOOLEAN), (r, v) -> r.started = v != null && v, r -> r.started)
        .documentation("Whether this row has reached the head and run its OnStart. A queued row has not, and has paid nothing.").add()
        .append(new KeyedCodec<>("NoteNames", new ArrayCodec<>(Codec.STRING, String[]::new)),
                (r, v) -> r.noteNames = v != null ? v : NO_NAMES, r -> r.noteNames)
        .documentation("Names of the carried strings.").add()
        .append(new KeyedCodec<>("NoteValues", new ArrayCodec<>(Codec.STRING, String[]::new)),
                (r, v) -> r.noteValues = v != null ? v : NO_NAMES, r -> r.noteValues)
        .documentation("The carried strings themselves, positionally matched to NoteNames.").add()
        .append(new KeyedCodec<>("NumberNames", new ArrayCodec<>(Codec.STRING, String[]::new)),
                (r, v) -> r.numberNames = v != null ? v : NO_NAMES, r -> r.numberNames)
        .documentation("Names of the carried data keys.").add()
        .append(new KeyedCodec<>("NumberValues", Codec.FLOAT_ARRAY),
                (r, v) -> r.numberValues = v != null ? v : NO_VALUES, r -> r.numberValues)
        .documentation("The carried values, positionally matched to NumberNames.").add()
        .build();

    private float seconds;
    private float elapsed;
    private boolean started;

    private String[] noteNames = NO_NAMES;
    private String[] noteValues = NO_NAMES;
    private String[] numberNames = NO_NAMES;
    private float[] numberValues = NO_VALUES;

    public TaskRow() {}

    public TaskRow(@Nonnull String key, @Nonnull String abilityId, @Nonnull String moveName, int level, float seconds)
    {
        super(key, abilityId, moveName, level);
        this.seconds = Math.max(0.05f, seconds);
    }

    // ======================== READING ========================
    public float seconds() {
        return this.seconds;
    }

    public float elapsed() {
        return this.elapsed;
    }

    public boolean started() {
        return this.started;
    }

    /** 0..1; a zero-length task reads as finished. */
    public float progress() {
        return this.seconds <= 0f ? 1f : Math.min(1f, this.elapsed / this.seconds);
    }

    public float remaining() {
        return Math.max(0f, this.seconds - this.elapsed);
    }

    // ======================== THE CLOCK ========================
    /** Marks the row as reaching the head, which is when it is charged; a queued row has paid nothing. */
    public void start() {
        this.started = true;
    }

    /** Re-quotes the duration at the head, for tasks authored with {@code reclock}. */
    public void reclock(float seconds) {
        this.seconds = Math.max(0.05f, seconds);
    }

    /** @return whether the work is now finished */
    public boolean advance(float deltaSeconds)
    {
        this.elapsed += Math.max(0f, deltaSeconds);
        return this.elapsed >= this.seconds;
    }

    // ======================== THE CARRY ========================
    /** Snapshots the starting cast's notes and numbers by name. */
    public void carry(@Nullable Map<String, String> notes, @Nullable Map<String, Float> numbers)
    {
        if (notes != null && !notes.isEmpty())
        {
            this.noteNames = new String[notes.size()];
            this.noteValues = new String[notes.size()];
            int i = 0;
            for (Map.Entry<String, String> entry : notes.entrySet())
            {
                this.noteNames[i] = entry.getKey();
                this.noteValues[i] = entry.getValue();
                i++;
            }
        }

        if (numbers != null && !numbers.isEmpty())
        {
            this.numberNames = new String[numbers.size()];
            this.numberValues = new float[numbers.size()];
            int i = 0;
            for (Map.Entry<String, Float> entry : numbers.entrySet())
            {
                this.numberNames[i] = entry.getKey();
                this.numberValues[i] = entry.getValue() != null ? entry.getValue() : 0f;
                i++;
            }
        }
    }

    /**
     * Restores the carry into a context about to run one of this task's bodies. Numbers whose
     * {@link DataKey} is no longer registered are dropped.
     */
    public void restore(@Nonnull AbilityContext ctx)
    {
        int notes = Math.min(this.noteNames.length, this.noteValues.length);
        for (int i = 0; i < notes; i++) ctx.setNote(this.noteNames[i], this.noteValues[i]);

        int numbers = Math.min(this.numberNames.length, this.numberValues.length);
        for (int i = 0; i < numbers; i++)
        {
            DataKey key = AbilityVocabulary.key(this.numberNames[i]);
            if (key != null) ctx.set(key, this.numberValues[i]);
        }
    }

    /** For readers outside the ability (HUD, menu, command). */
    @Nullable
    public String noteOf(@Nullable String name)
    {
        if (name == null) return null;
        int notes = Math.min(this.noteNames.length, this.noteValues.length);
        for (int i = 0; i < notes; i++)
        {
            if (name.equals(this.noteNames[i])) return this.noteValues[i];
        }
        return null;
    }

    public float numberOf(@Nullable String name, float fallback)
    {
        if (name == null) return fallback;
        int numbers = Math.min(this.numberNames.length, this.numberValues.length);
        for (int i = 0; i < numbers; i++)
        {
            if (name.equals(this.numberNames[i])) return this.numberValues[i];
        }
        return fallback;
    }

    /** A fresh map in carry order; never null. */
    @Nonnull
    public Map<String, String> notes()
    {
        int count = Math.min(this.noteNames.length, this.noteValues.length);
        Map<String, String> out = new LinkedHashMap<>(Math.max(4, count));
        for (int i = 0; i < count; i++) out.put(this.noteNames[i], this.noteValues[i]);
        return out;
    }

    public TaskRow copy()
    {
        TaskRow copy = new TaskRow(this.key, this.abilityId, this.moveName, this.level, this.seconds);
        copy.elapsed = this.elapsed;
        copy.started = this.started;
        copy.noteNames = this.noteNames.clone();
        copy.noteValues = this.noteValues.clone();
        copy.numberNames = this.numberNames.clone();
        copy.numberValues = this.numberValues.clone();
        return copy;
    }
}
