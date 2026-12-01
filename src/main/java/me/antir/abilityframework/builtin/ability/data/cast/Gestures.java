package me.antir.abilityframework.builtin.ability.data.cast;

import me.antir.abilityframework.builtin.ability.data.program.MoveBinds;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Every gesture any ability binds, folded into one server-wide table at load.
 *
 * <ul>
 * <li>A gesture ({@code "Interaction": "Use", "Taps": 2}, or a movement state such as
 *     {@code "Sneaking"}) compiles to an ordinary {@link Inputs} id derived from its spec, so
 *     {@code MoveBinds} binds it like {@code Primary}, and identical specs share one id.</li>
 * <li>A track is one thing an entity keeps a tap sequence for (a state set or a button). It carries
 *     the widest demand of its rows, which decides whether a sequence may still grow; each row's own
 *     thresholds are re-checked when it fires.</li>
 * <li>{@link #watchedMask()} is 0 when no content authors a state gesture, so the watcher can return
 *     before touching an entity.</li>
 * </ul>
 */
public final class Gestures
{
    public static final int NO_TRACK = -1;

    // ======================== EDGES ========================
    /** The state turned on. The default, and the only edge a button has. */
    public static final int ENTER = 0;
    /** The state turned off (e.g. landing, for a jump-counter reset). */
    public static final int EXIT = 1;
    /** A completed sequence of exactly {@code Taps} quick presses. Implied by {@code Taps > 1}. */
    public static final int TAP = 2;

    /** Parses an authored edge; absent or unknown is {@link #ENTER}. */
    public static int edge(@Nullable String name)
    {
        if (name == null || name.isEmpty()) return ENTER;
        if (name.equalsIgnoreCase("Exit")) return EXIT;
        if (name.equalsIgnoreCase("Tap")) return TAP;
        return ENTER;
    }

    public static String edgeName(int edge)
    {
        return switch (edge)
        {
            case EXIT -> "Exit";
            case TAP -> "Tap";
            default -> "Enter";
        };
    }

    private static final int[] NO_INTS = new int[0];
    private static final float[] NO_FLOATS = new float[0];

    // ======================== DEFAULTS ========================
    /** Longest hold still counted as a tap rather than as a hold. */
    public static final float DEFAULT_TAP_SECONDS = 0.25f;
    /** Longest gap between consecutive presses of one sequence. */
    public static final float DEFAULT_REPEAT_SECONDS = 0.4f;

    // ======================== THE PUBLISHED TABLE ========================
    // Volatile: published from the asset thread, read from world threads.
    private static volatile Table table = Table.EMPTY;

    private Gestures() {}

    /** One immutable snapshot, swapped as a single reference so readers never see half a reload. */
    private static final class Table
    {
        static final Table EMPTY = new Table(NO_INTS, NO_INTS, NO_INTS, NO_INTS, NO_FLOATS, NO_INTS, NO_INTS,
            NO_FLOATS, NO_FLOATS, NO_INTS, 0);

        /** The derived {@link Inputs} id this row's moves bind. */
        final int[] rowInput;
        /** The movement states for a polled gesture, or 0 for a button one. */
        final int[] rowMask;
        final int[] rowEdge;
        final int[] rowTaps;
        final float[] rowTapSeconds;

        /** A track's identity: a state mask, or {@code -(buttonId + 1)}. */
        final int[] trackKey;
        /** The most taps any TAP row on this track wants. */
        final int[] trackMaxTaps;
        final float[] trackTapSeconds;
        final float[] trackRepeatSeconds;
        /** Rows by track, CSR: track {@code t} owns {@code [byTrack[t], byTrack[t + 1])}. */
        final int[] byTrack;
        final int watched;

        Table(int[] rowInput, int[] rowMask, int[] rowEdge, int[] rowTaps, float[] rowTapSeconds,
              int[] trackKey, int[] trackMaxTaps, float[] trackTapSeconds, float[] trackRepeatSeconds,
              int[] byTrack, int watched)
        {
            this.rowInput = rowInput;
            this.rowMask = rowMask;
            this.rowEdge = rowEdge;
            this.rowTaps = rowTaps;
            this.rowTapSeconds = rowTapSeconds;
            this.trackKey = trackKey;
            this.trackMaxTaps = trackMaxTaps;
            this.trackTapSeconds = trackTapSeconds;
            this.trackRepeatSeconds = trackRepeatSeconds;
            this.byTrack = byTrack;
            this.watched = watched;
        }
    }

    // ======================== COMPILE ========================
    private static final List<Row> PENDING = new ArrayList<>();

    private record Row(int input, int button, int mask, int edge, int taps, float tapSeconds,
                       float repeatSeconds) {}

    public static synchronized void beginLoad() {
        PENDING.clear();
    }

    /**
     * Declares a gesture and returns the {@link Inputs} id its moves bind, or {@link Inputs#NONE}.
     * A {@code base} that {@link MoveStates} knows is polled; anything else is a button. A plain
     * single-press button is not a gesture: it returns the button id and gains no track.
     */
    public static synchronized int intern(@Nullable String base, int edge, int taps, float tapSeconds,
                                          float repeatSeconds)
    {
        if (base == null || base.isEmpty()) return Inputs.NONE;

        int mask = MoveStates.indexOf(base);
        taps = Math.max(1, taps);
        // Taps > 1 implies the tap edge, whatever edge was written.
        if (taps > 1) edge = TAP;
        if (tapSeconds <= 0.0f) tapSeconds = DEFAULT_TAP_SECONDS;
        if (repeatSeconds <= 0.0f) repeatSeconds = DEFAULT_REPEAT_SECONDS;

        if (mask == 0 && edge == ENTER && taps <= 1) return Inputs.intern(base);

        String derived = derive(base, edge, taps, tapSeconds, repeatSeconds);
        int input = Inputs.intern(derived);

        // The same spec from another ability is the same row.
        for (Row existing : PENDING)
        {
            if (existing.input == input) return input;
        }

        int button = mask != 0 ? Inputs.NONE : Inputs.intern(base);
        PENDING.add(new Row(input, button, mask, edge, taps, tapSeconds, repeatSeconds));
        return input;
    }

    /**
     * The canonical spelling for a spec (e.g. {@code Use#2}). Default windows are omitted so writing
     * a default explicitly is the same gesture as omitting it.
     */
    private static String derive(String base, int edge, int taps, float tapSeconds, float repeatSeconds)
    {
        StringBuilder out = new StringBuilder(base);
        if (edge != TAP) out.append('/').append(edgeName(edge));
        else out.append('#').append(taps);

        if (edge == TAP && (tapSeconds != DEFAULT_TAP_SECONDS || repeatSeconds != DEFAULT_REPEAT_SECONDS))
            out.append('(').append(tapSeconds).append(',').append(repeatSeconds).append(')');
        return out.toString();
    }

    /** Folds the gathered rows into tracks and publishes them. Called once, at the end of a load. */
    public static synchronized void install()
    {
        if (PENDING.isEmpty())
        {
            table = Table.EMPTY;
            return;
        }

        // Distinct track keys, first-seen order. A handful at most, so a list scan is fine.
        List<Integer> keys = new ArrayList<>();
        for (Row row : PENDING)
        {
            int key = keyOf(row);
            if (!keys.contains(key)) keys.add(key);
        }

        int trackCount = keys.size();
        int[] trackKey = new int[trackCount];
        int[] trackMaxTaps = new int[trackCount];
        float[] trackTapSeconds = new float[trackCount];
        float[] trackRepeatSeconds = new float[trackCount];
        for (int i = 0; i < trackCount; i++) trackKey[i] = keys.get(i);

        int count = PENDING.size();
        int[] byTrack = new int[trackCount + 1];
        int[] rowTrack = new int[count];

        int watched = 0;
        for (int i = 0; i < count; i++)
        {
            Row row = PENDING.get(i);
            int track = keys.indexOf(keyOf(row));
            rowTrack[i] = track;
            byTrack[track + 1]++;

            if (row.edge != TAP) continue;
            if (row.taps > trackMaxTaps[track]) trackMaxTaps[track] = row.taps;
            if (row.tapSeconds > trackTapSeconds[track]) trackTapSeconds[track] = row.tapSeconds;
            if (row.repeatSeconds > trackRepeatSeconds[track]) trackRepeatSeconds[track] = row.repeatSeconds;
        }
        for (int i = 1; i < byTrack.length; i++) byTrack[i] += byTrack[i - 1];

        // Pack rows into their CSR ranges.
        int[] cursor = byTrack.clone();
        int[] rowInput = new int[count];
        int[] rowMask = new int[count];
        int[] rowEdge = new int[count];
        int[] rowTaps = new int[count];
        float[] rowTapSeconds = new float[count];
        for (int i = 0; i < count; i++)
        {
            Row row = PENDING.get(i);
            int at = cursor[rowTrack[i]]++;
            rowInput[at] = row.input;
            rowMask[at] = row.mask;
            rowEdge[at] = row.edge;
            rowTaps[at] = row.taps;
            rowTapSeconds[at] = row.tapSeconds;
            watched |= row.mask;
        }

        table = new Table(rowInput, rowMask, rowEdge, rowTaps, rowTapSeconds, trackKey, trackMaxTaps,
            trackTapSeconds, trackRepeatSeconds, byTrack, watched);

        PENDING.clear();
    }

    /** A polled track is its state mask (positive); a button track is the negated button id. */
    private static int keyOf(Row row) {
        return row.mask != 0 ? row.mask : -(row.button + 1);
    }

    public static int buttonKey(int buttonInput) {
        return -(buttonInput + 1);
    }

    // ======================== RUNTIME ========================
    /** Union of every polled gesture's states; entities mask their live bits against it. */
    public static int watchedMask() {
        return table.watched;
    }

    public static int trackCount() {
        return table.trackKey.length;
    }

    /** The state mask of a polled track, or 0 for a button track. */
    public static int trackMask(int track)
    {
        int key = table.trackKey[track];
        return key > 0 ? key : 0;
    }

    public static int trackMaxTaps(int track) {
        return table.trackMaxTaps[track];
    }

    /** The loosest "still a tap" window on this track: whether a press joins a sequence. */
    public static float trackTapSeconds(int track) {
        return table.trackTapSeconds[track];
    }

    /** The widest gap this track's rows tolerate: how long a short sequence waits to resolve. */
    public static float trackRepeatSeconds(int track) {
        return table.trackRepeatSeconds[track];
    }

    public static int trackOf(int key)
    {
        int[] keys = table.trackKey;
        for (int i = 0; i < keys.length; i++)
        {
            if (keys[i] == key) return i;
        }
        return NO_TRACK;
    }

    public static int rowStart(int track) {
        return table.byTrack[track];
    }

    /** Exclusive. */
    public static int rowEnd(int track) {
        return table.byTrack[track + 1];
    }

    public static int rowInput(int row) {
        return table.rowInput[row];
    }

    public static int rowEdge(int row) {
        return table.rowEdge[row];
    }

    public static int rowTaps(int row) {
        return table.rowTaps[row];
    }

    /** This row's own tap window, re-checked when it fires (the track's maximum only keeps the sequence open). */
    public static float rowTapSeconds(int row) {
        return table.rowTapSeconds[row];
    }

    /** Whether any gesture counts taps of this button; if not, a press skips tap bookkeeping. */
    public static boolean tapsButton(int buttonInput)
    {
        if (buttonInput == Inputs.NONE) return false;
        return trackOf(buttonKey(buttonInput)) != NO_TRACK;
    }

    /**
     * The polled states an ability's binds arm (an entity's arm mask is built from this). Button
     * gestures need no watch: the interaction layer delivers those presses.
     */
    public static int armedBy(@Nullable MoveBinds binds)
    {
        Table snapshot = table;
        if (binds == null || binds.isEmpty() || snapshot.watched == 0) return 0;

        int mask = 0;
        for (int i = 0; i < snapshot.rowMask.length; i++)
        {
            if (snapshot.rowMask[i] == 0) continue;
            if (binds.binds(snapshot.rowInput[i])) mask |= snapshot.rowMask[i];
        }
        return mask;
    }
}
