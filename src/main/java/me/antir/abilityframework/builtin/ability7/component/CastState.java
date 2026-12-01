package me.antir.abilityframework.builtin.ability7.component;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

/**
 * The cast state machine's data, one struct per lane (D10). Always present on casters: a cast is a
 * field flip, never an archetype move ({@code /castbench}, 2026-10-13).
 */
public final class CastState implements Component<EntityStore>
{
    public static final int LANE_MAIN = 0;
    public static final int LANE_PARALLEL = 1;
    public static final int LANES = 2;

    public static final int IDLE = 0;
    public static final int CHARGE = 1;
    public static final int ACTIVE = 2;
    public static final int RECOVER = 3;

    /** Driven by the compiler-generated interaction shell (players). */
    public static final int DRIVER_SHELL = 0;
    /** Driven by direct press/release calls (NPCs, commands, triggers); the server times everything. */
    public static final int DRIVER_SERVER = 1;

    public final Lane[] lanes = { new Lane(), new Lane() };
    /** Cast ids are per caster and only need to tell one cast from the next. */
    public int nextCastId = 1;

    public Lane lane(int lane) {
        return lanes[lane];
    }

    public boolean anyActive() {
        return lanes[0].phase != IDLE || lanes[1].phase != IDLE;
    }

    /** Whether the tick system has anything to do: a running lane or a Dodge-key press still settling. */
    public boolean needsTick() {
        return anyActive() || pending.active;
    }

    /**
     * A Dodge-key press waiting to learn whether it was a dodge or the start of a run (the Dodge key is
     * the sprint key, and the client reports the same edge for both).
     */
    public final Pending pending = new Pending();

    /**
     * The binding table: per key (InteractionType ordinal), the moves its bound chain's candidates stand
     * for, in candidate order, packed as {@code slot << 8 | move}. Written by the binder with the chain;
     * read by the generic gates, which carry only a candidate index.
     */
    public final int[][] keyMoves = new int[com.hypixel.hytale.protocol.InteractionType.VALUES.length][];

    public static int pack(int slot, int move) {
        return slot << 8 | (move & 0xFF);
    }

    public static int slotOf(int packed) {
        return packed >> 8;
    }

    public static int moveOf(int packed) {
        return packed & 0xFF;
    }

    /** The packed move behind candidate {@code index} of {@code key}, or -1. */
    public int keyMove(com.hypixel.hytale.protocol.InteractionType key, int index)
    {
        int[] row = keyMoves[key.ordinal()];
        return row != null && index >= 0 && index < row.length ? row[index] : -1;
    }

    /** Per key (InteractionType ordinal): tick of its last press through a generated chain, for double taps. */
    public final long[] lastPress = new long[com.hypixel.hytale.protocol.InteractionType.VALUES.length];

    /** The last steer report (MovementDirection ordinal) and its tick, for the Dodge-key press right after it. */
    public int lastSteer = -1;
    public long lastSteerTick = Long.MIN_VALUE / 2;

    /** The charge HUD is up (so the tick system must run once more to take it down). */
    public boolean hudShown;

    /** Tick it last stood on ground (or climbed or swam), for AirTime. */
    public long groundTick;
    /** Crouch gestures: whether crouch was down last tick, and the tick of the last time it went down. */
    public boolean crouchHeld;
    public long crouchTick = Long.MIN_VALUE / 2;

    public static final class Pending
    {
        public boolean active;
        public int slot = -1;
        public int move = -1;
        public long decideTick;
        public int pollsLeft;
        /** How the caster was moving at the press, carried to the cast it becomes. */
        public float moveX, moveZ;
        public boolean moved;
        /** Look at the press (yaw, pitch); NaN when unknown. */
        public float yaw = Float.NaN, pitch = Float.NaN;
        /** The way the keys steered at the press (MovementDirection ordinal) once the client reported it; -1 until then. */
        public int steer = -1;
        public long pressTick;
        /** Presses of the key in this train (the client re-sends the press while the key is held). */
        public int train;
        public long trainExpiry;
    }

    @Override
    public Component<EntityStore> clone() {
        return new CastState();
    }

    public static final class Lane
    {
        public int phase = IDLE;
        public int slot = -1;
        public int move = -1;
        public int driver;
        public int castId;
        /** This cast's kill switch and live-part count, shared with what it spawns; null while idle. */
        @javax.annotation.Nullable
        public me.antir.abilityframework.builtin.ability7.runtime.CastToken token;
        public long startTick;
        public long phaseStartTick;
        /** Stages completed so far. */
        public int stage;
        public long stageStartTick;
        /** Absolute tick the next stage completes; Long.MAX_VALUE at the top. */
        public long nextStageTick = Long.MAX_VALUE;
        public int chainId = -1;
        public long lastChainTick;
        /** Earliest tick this lane needs the tick system again. */
        public long nextWakeTick = Long.MAX_VALUE;
        public long phaseEndTick = Long.MAX_VALUE;
        /** Per move timer: absolute tick it next fires; 0 = not started in this phase. */
        public long[] everyNext = new long[0];
        public int nextAt;
        /** Seconds of pushback taken this cast, against the move's MaxTotal. */
        public float pushbackTotal;
        /** Horizontal movement at the press (client velocity, blocks per second), so a dash or a directional
         * animation follows the keys held when it was pressed, not the slide of the last one. */
        public float moveX, moveZ;
        public boolean moved;
        /** Look at the press for a settled Dodge-key press (it fires ticks later); NaN = read it live. */
        public float aimYaw = Float.NaN, aimPitch = Float.NaN;
        /** The way the keys steered at the press (MovementDirection ordinal), or -1 when only velocity is known. */
        public int steer = -1;
        /** Each stage's length in ticks as of the press, for the charge HUD. */
        public long[] stageLen = new long[0];
        /** This cast charges (an optional charge with no card for it does not: the move is instant). */
        public boolean charging;
        /** Snapshot taken at release. */
        public float charge;
        public float chargeTime;
        public float chargeRatio;
        /** The Chain step this release ran (the {@code Chain} term). */
        public int chainStep;
        /** The special (pattern slot) the client claims this release plays, or -1. */
        public int special = -1;
        /** Gate costs actually paid, for refunds: per cost entry. */
        public float[] paid = new float[4];
        public boolean costsPaidAtGate;
        /** Modes on show: the mode in force whose effect is on (-1 none), and the lit toggles' bits. */
        public int shownMode = -1;
        /** The chosen mode as of the last show, so a change the player made (already announced) is not announced twice. */
        public int shownChosen = -1;
        public long shownToggles;

        public boolean idle() {
            return phase == IDLE;
        }

        /** Who this cast's {@code Select Once} has hit; cleared with the lane. */
        public final me.antir.abilityframework.builtin.ability7.runtime.HitMemory struck = new me.antir.abilityframework.builtin.ability7.runtime.HitMemory();

        public void reset()
        {
            struck.clear();
            phase = IDLE;
            slot = -1;
            move = -1;
            token = null;
            stage = 0;
            chainId = -1;
            nextStageTick = Long.MAX_VALUE;
            nextWakeTick = Long.MAX_VALUE;
            phaseEndTick = Long.MAX_VALUE;
            java.util.Arrays.fill(everyNext, 0L);
            nextAt = 0;
            pushbackTotal = 0f;
            charge = chargeTime = chargeRatio = 0f;
            chainStep = -1;
            special = -1;
            charging = false;
            costsPaidAtGate = false;
            shownMode = -1;
            shownChosen = -1;
            shownToggles = 0L;
            java.util.Arrays.fill(paid, 0f);
        }
    }
}
