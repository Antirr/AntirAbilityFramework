package me.antir.abilityframework.builtin.ability7.component;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import java.util.Arrays;

/**
 * Per-part components (D9). Added at spawn only when the definition has the part, so the archetype
 * decides which systems ever see an entity.
 */
public final class OwnedParts
{
    private OwnedParts() {}

    /** {@code Every} timers: one absolute next-fire tick per timer; a tick is one compare per timer. */
    public static final class Timers implements Component<EntityStore>
    {
        public long[] next = new long[0];

        @Override
        public Component<EntityStore> clone()
        {
            Timers c = new Timers();
            c.next = next.clone();
            return c;
        }
    }

    /** {@code Motion}: per-state movement; the state lives on {@link Owned}. */
    public static final class Motion implements Component<EntityStore>
    {
        /** Drift heading, re-picked now and then. */
        public float driftX, driftZ;
        public long nextDriftTick;
        public float velY;
        /** A Travel with Impact that met a block: it stays put until its state changes. */
        public boolean stopped;
        /** A Follow has been placed at its station once (for {@code Station}). */
        public boolean placed;
        /** The velocity a Follow last moved at (a swept orb), which a Coast leaves with. */
        public float sweepX, sweepY, sweepZ;
        /** A Coast's own velocity, set on its first tick in the state. */
        public boolean coasting;
        public float coastX, coastY, coastZ;

        /** Forgets what the previous state's motion left (a state change). */
        public void restart()
        {
            stopped = false;
            placed = false;
            coasting = false;
            velY = 0f;
        }

        @Override
        public Component<EntityStore> clone() {
            return new Motion();
        }
    }

    /**
     * {@code Pool}: an energy store that drains (or fills) at {@link #rate} per second, integrated lazily from
     * an anchor tick so a read costs no write. Empty ends the entity with Depleted (the lifecycle tick checks).
     */
    public static final class Pool implements Component<EntityStore>
    {
        public float max;
        public float rate;
        public boolean paused;
        /** The value at {@link #anchor}. */
        public float value;
        public long anchor;

        public float current(long tick, int tps)
        {
            if (paused || rate == 0f) return value;
            float v = value + rate * (tick - anchor) / Math.max(1, tps);
            return Math.max(0f, Math.min(max, v));
        }

        public float fraction(long tick, int tps) {
            return max > 0f ? current(tick, tps) / max : 0f;
        }

        public boolean empty(long tick, int tps) {
            return max > 0f && current(tick, tps) <= 0f;
        }

        /**
         * Saved for a {@code Persist} entity: {@link #value} is only fresh because the lifecycle settles a persisted
         * pool every second; the anchor is re-set to the first tick after a load.
         */
        public static final com.hypixel.hytale.codec.builder.BuilderCodec<Pool> CODEC =
            com.hypixel.hytale.codec.builder.BuilderCodec.builder(Pool.class, Pool::new)
                .append(new com.hypixel.hytale.codec.KeyedCodec<>("Max", com.hypixel.hytale.codec.Codec.FLOAT), (p, v) -> p.max = v != null ? v : 0f, p -> p.max).add()
                .append(new com.hypixel.hytale.codec.KeyedCodec<>("Rate", com.hypixel.hytale.codec.Codec.FLOAT), (p, v) -> p.rate = v != null ? v : 0f, p -> p.rate).add()
                .append(new com.hypixel.hytale.codec.KeyedCodec<>("Paused", com.hypixel.hytale.codec.Codec.BOOLEAN), (p, v) -> p.paused = v != null && v, p -> p.paused).add()
                .append(new com.hypixel.hytale.codec.KeyedCodec<>("Value", com.hypixel.hytale.codec.Codec.FLOAT), (p, v) -> p.value = v != null ? v : 0f, p -> p.value).add()
                .build();

        /** Folds the elapsed drain into the value, so a change of rate or pause applies from now (and a save is fresh). */
        public void settle(long tick, int tps)
        {
            value = current(tick, tps);
            anchor = tick;
        }

        public void add(float delta, long tick, int tps)
        {
            settle(tick, tps);
            value = Math.max(0f, Math.min(max, value + delta));
        }

        public void set(float to, long tick, int tps)
        {
            settle(tick, tps);
            value = Math.max(0f, Math.min(max, to));
        }

        public void setPaused(boolean to, long tick, int tps)
        {
            settle(tick, tps);
            paused = to;
        }

        public void setRate(float to, long tick, int tps)
        {
            settle(tick, tps);
            rate = to;
        }

        @Override
        public Component<EntityStore> clone()
        {
            Pool c = new Pool();
            c.max = max;
            c.rate = rate;
            c.paused = paused;
            c.value = value;
            c.anchor = anchor;
            return c;
        }
    }

    /** {@code Area}: who is inside, so enter and leave fire once each. */
    public static final class Area implements Component<EntityStore>
    {
        @SuppressWarnings("unchecked")
        public Ref<EntityStore>[] inside = new Ref[8];
        public int count;
        public long nextCheckTick;

        public boolean contains(Ref<EntityStore> ref)
        {
            for (int i = 0; i < count; i++)
            {
                if (OwnedRoster.same(inside[i], ref)) return true;
            }
            return false;
        }

        public void add(Ref<EntityStore> ref)
        {
            if (count == inside.length) inside = Arrays.copyOf(inside, count * 2);
            inside[count++] = ref;
        }

        public void removeAt(int i)
        {
            inside[i] = inside[--count];
            inside[count] = null;
        }

        @Override
        public Component<EntityStore> clone() {
            return new Area();
        }
    }
}
