package me.antir.abilityframework.builtin.ability3.core.triggers;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import me.antir.abilityframework.builtin.ability3.core.dispatch.Variants;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Activates on an EDGE of one of the engine's replicated movement states — the door behind
 * "tap sprint to dodge", "double-tap sneak to slip", "hold crouch to enter a stance". Fired
 * by {@code MovementStateSystem}, which diffs {@link Variants#movementBits} each tick, so the
 * state vocabulary is literally the variant vocabulary: {@code "Sprinting"} names the same
 * bool here as in a {@code "Variants"} gate.
 *
 * <pre>{"Type": "OnMovementState", "State": "Sprinting", "Edge": "Tap"}
 * {"Type": "OnMovementState", "State": "Sneaking", "Edge": "Tap", "Taps": 2}
 * {"Type": "OnMovementState", "State": "Airborne", "Edge": "Enter"}</pre>
 *
 * <p><b>Why an edge and not a variant.</b> A variant only STEERS a press that already
 * happened ("dodge, but I'm sprinting"); it cannot start a cast. This trigger is the other
 * half — the state change itself is the activation.
 *
 * <p><b>{@code Tap} vs hold.</b> A tap is counted on RELEASE and only if the state was held no
 * longer than {@link #tapSeconds} — so tapping sprint dodges while holding sprint still just
 * sprints. {@code Enter} fires on press instead, regardless of duration.
 *
 * <p><b>Tap counts don't interfere.</b> Presses accumulate into a SEQUENCE (each within
 * {@code RepeatSeconds} of the last) and the sequence resolves to exactly one count, firing
 * only the doors whose {@code Taps} equals it — a double tap never fires the single-tap door on
 * its way through. The cost of that is latency, and it is charged only where it is owed: the
 * detector waits for the repeat window ONLY when some armed door on that state wants more taps
 * than have arrived. With nothing but {@code Taps:1} doors — the overwhelmingly common case, and
 * the dodge's — a tap resolves the instant the key comes up.
 *
 * <p><b>{@code MaxDrift}.</b> Duration alone cannot separate a key flick from a genuinely short
 * burst of movement — both are a press and a release 0.2s apart. {@code MaxDrift} adds the missing
 * axis by bounding how far the entity actually TRAVELLED while the key was down, so a gesture can
 * be authored as "tap this without going anywhere". It is measured over the whole press (not just
 * endpoint to endpoint) and every press of a sequence must satisfy it.
 */
public class OnMovementStateTrigger extends EventTrigger<Void>
{
    /**
     * The watchable states, each pinned to its {@link Variants} core bit. Deliberately the
     * seven movement bits only: provider-backed variant names (channel/marker/flag) have their
     * own doors and no meaningful press/release duration.
     */
    public enum State
    {
        Sprinting(Variants.SPRINTING),
        Walking(Variants.WALKING),
        Running(Variants.RUNNING),
        Sneaking(Variants.SNEAKING),
        Airborne(Variants.AIRBORNE),
        Swimming(Variants.SWIMMING),
        Climbing(Variants.CLIMBING),
        Gliding(Variants.GLIDING),
        Mounted(Variants.MOUNTED);

        public static final EnumCodec<State> CODEC = new EnumCodec<>(State.class);

        private final int bit;

        State(int bit) {
            this.bit = bit;
        }

        /** This state's variant bit, so the watcher tests the mask it already computed. */
        public int bit() {
            return bit;
        }
    }

    public enum Edge
    {
        /** The state turned ON, however briefly. */
        Enter,
        /** The state turned OFF, however long it was held. */
        Exit,
        /**
         * A completed tap SEQUENCE of exactly {@link #taps} quick presses — the multiplicity
         * lives in {@code Taps}, not in the edge, which is what keeps single and double taps
         * from firing over each other.
         */
        Tap;

        public static final EnumCodec<Edge> CODEC = new EnumCodec<>(Edge.class);
    }

    public static final BuilderCodec<OnMovementStateTrigger> CODEC =
        BuilderCodec.builder(OnMovementStateTrigger.class, OnMovementStateTrigger::new, Trigger.ABSTRACT_CODEC)
            .append(new KeyedCodec<>("State", State.CODEC), (t, v) -> t.state = v, t -> t.state)
            .documentation("A single movement state to watch — shorthand for a one-entry States. The same "
                + "names the \"Variants\" gate uses: Sprinting, Walking, Running, Sneaking, Airborne, "
                + "Swimming, Climbing, Gliding, Mounted.").add()
            .append(new KeyedCodec<>("States", Codec.STRING_ARRAY), (t, v) -> t.stateNames = v != null ? v : NO_STRINGS, t -> t.stateNames)
            .documentation("Watch a SET of states as one signal: the door sees an edge only when membership "
                + "of the whole set changes, so moving between two states in it (the engine handing off "
                + "Walking to Sprinting as you turn to face your run) is NOT a release. This is what makes a "
                + "movement-key door fire omnidirectionally — sprint alone is forward-only engine-side. "
                + "Overrides State when both are given.").add()
            .append(new KeyedCodec<>("Edge", Edge.CODEC), (t, v) -> t.edge = v != null ? v : Edge.Tap, t -> t.edge)
            .documentation("Enter (state turned on), Exit (turned off), or Tap (a completed sequence of "
                + "Taps quick presses — the default, so holding the key keeps its normal meaning).").add()
            .<Integer>append(new KeyedCodec<>("Taps", Codec.INTEGER), (t, v) -> t.taps = v != null && v > 0 ? v : 1, t -> t.taps)
            .documentation("Tap only: how many quick presses complete this door — 1 (default) single tap, "
                + "2 double tap, 3 triple. A sequence resolves to EXACTLY ONE count, so a Taps:1 door and a "
                + "Taps:2 door on the same state never fire off each other.").add()
            .<Float>append(new KeyedCodec<>("TapSeconds", Codec.FLOAT), (t, v) -> t.tapSeconds = v != null ? v : 0.25f, t -> t.tapSeconds)
            .documentation("Tap only: longest hold still counted as a tap rather than a hold (default 0.25).").add()
            .<Float>append(new KeyedCodec<>("RepeatSeconds", Codec.FLOAT), (t, v) -> t.repeatSeconds = v != null ? v : 0.4f, t -> t.repeatSeconds)
            .documentation("Tap only: longest gap between consecutive presses of one sequence (default 0.4). "
                + "Also how long a shorter sequence waits to be sure no further tap is coming — but ONLY when "
                + "some door on this state actually wants more taps, so a lone Taps:1 door stays instant.").add()
            .<Float>append(new KeyedCodec<>("DebounceSeconds", Codec.FLOAT), (t, v) -> t.debounceSeconds = v != null ? v : 0.1f, t -> t.debounceSeconds)
            .documentation("Minimum gap between two fires of THIS state (default 0.1) — swallows the "
                + "state flutter the engine reports around slides, landings and step-ups.").add()
            .<Float>append(new KeyedCodec<>("MaxDrift", Codec.FLOAT), (t, v) -> t.maxDrift = v != null ? v : 0.0f, t -> t.maxDrift)
            .documentation("Tap only: how far the entity may actually TRAVEL during a press and still have it "
                + "count (blocks, straight-line, 0 = unlimited, the default). Time alone can't tell a key flick "
                + "from a real short burst of movement; this can. Every press of the sequence must stay inside "
                + "it, so a door asking for a stationary double tap never fires off a player who walked.").add()
            .build();

    private State state;
    private String[] stateNames = NO_STRINGS;
    /** Union of the watched states' variant bits, folded at link; the watcher keys everything off this. */
    private int stateMask;
    private Edge edge = Edge.Tap;
    private int taps = 1;
    private float tapSeconds = 0.25f;
    private float repeatSeconds = 0.4f;
    private float debounceSeconds = 0.1f;
    private float maxDrift = 0.0f;
    /** {@link #maxDrift} squared, folded at link so the watcher never takes a square root. */
    private double maxDriftSquared;

    /** The watched set as one bit union — a single {@code State} is just a one-bit mask. */
    public int stateMask() {
        return stateMask;
    }

    public Edge edge() {
        return edge;
    }

    public int taps() {
        return taps;
    }

    public float tapSeconds() {
        return tapSeconds;
    }

    public float repeatSeconds() {
        return repeatSeconds;
    }

    public float debounceSeconds() {
        return debounceSeconds;
    }

    /** Blocks of travel allowed during a press, 0 when the door doesn't care. */
    public float maxDrift() {
        return maxDrift;
    }

    /** The guard the watcher actually tests, in squared blocks; 0 means unguarded. */
    public double maxDriftSquared() {
        return maxDriftSquared;
    }

    @Override
    public TriggerFamily<Void> family() {
        return TriggerFamily.ON_MOVEMENT_STATE;
    }

    @Override
    public void link(LinkContext ctx)
    {
        stateMask = 0;
        for (String name : stateNames)
        {
            State watched = parse(name);
            if (watched == null) ctx.error("unknown movement state \"" + name + "\"");
            else stateMask |= watched.bit();
        }
        // "State" is one-entry sugar; "States" wins when both are authored.
        if (stateMask == 0) stateMask = (state != null ? state : State.Sprinting).bit();

        if (maxDrift < 0.0f) ctx.error("MaxDrift must be >= 0");
        maxDriftSquared = (double) maxDrift * maxDrift;

        if (edge != Edge.Tap)
        {
            // A press with no release has no travel to measure, so this would silently do nothing.
            if (maxDrift > 0.0f) ctx.error("MaxDrift applies only to Edge: Tap");
            return;
        }
        if (tapSeconds <= 0.0f) ctx.error("TapSeconds must be > 0");
        if (taps > 1 && repeatSeconds <= 0.0f) ctx.error("RepeatSeconds must be > 0 when Taps > 1");
    }

    private static State parse(String name)
    {
        for (State candidate : State.values())
            if (candidate.name().equalsIgnoreCase(name)) return candidate;
        return null;
    }
}
