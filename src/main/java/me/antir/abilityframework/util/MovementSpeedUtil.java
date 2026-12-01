package me.antir.abilityframework.util;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.MovementSettings;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.components.MovementOverrides;
import me.antir.abilityframework.data.movement.MovementFields;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * How a module says how an entity moves — the one API in front of {@link MovementOverrides}, and the
 * reason several modules that know nothing about each other can bend the same sixty floats without
 * anybody losing anything.
 *
 * <h2>The whole contract in three sentences</h2>
 * You publish under a NAME you choose. Publishing again under that name REPLACES what you said last
 * time; clearing it withdraws exactly your contribution and nothing else. You never have to know
 * what anyone else has published, in what order they did it, or whether they are still there.
 *
 * <pre>
 * // The common case: "everything about you is 30% slower while this holds"
 * MovementSpeedUtil.bend("Charging").percent("Ground", -0.3f).publish(store, ref);
 *
 * // Several fields, some of them absolute, with a backstop clock
 * MovementSpeedUtil.bend("Stance")
 *     .multiply("Fly", 2.0f)
 *     .percent("Speed", 0.15f)
 *     .set("JumpForce", 0.0f)
 *     .seconds(8.0f)
 *     .publish(store, ref);
 *
 * MovementSpeedUtil.clear(store, ref, "Stance");
 * </pre>
 *
 * <h2>Choosing a mode</h2>
 * <ul>
 *   <li>{@link Bend#percent} — a BONUS or a malus that ought to add up with others of its kind.
 *       +30% and +50% is +80%. This is what an attribute, a buff or a debuff almost always wants.</li>
 *   <li>{@link Bend#multiply} — a RESTRICTION that must hold whatever else is going on. A charge's
 *       "you move at 30% while holding this" is not negotiable by a haste buff, and only a
 *       compounding factor keeps it that way.</li>
 *   <li>{@link Bend#add} — flat units of the field itself; {@link Bend#set} — an override, and the
 *       only mode a boolean field takes.</li>
 * </ul>
 *
 * <h2>Naming a source</h2>
 * The name is the identity of your contribution and the only thing that can withdraw it, so make it
 * one nothing else will pick: a module prefix and what it is for. A name derived from something —
 * an ability id, an attribute's output key — beats a hand-written one, because a hand-written name
 * is one more thing the removal elsewhere can spell differently, and a bend whose withdrawal never
 * matches is a player who walks strangely for the rest of the session.
 *
 * <h2>Players only</h2>
 * {@link MovementSettings} is the client's copy of the movement simulation, pushed over a packet. An
 * entity with no player behind it has nothing to push to and is left alone — publishing on one is
 * harmless and does nothing.
 */
public final class MovementSpeedUtil
{
    private MovementSpeedUtil() {} // Utility class

    /** Opens a bend to be described and then published. */
    public static Bend bend(@Nonnull String source) {
        return new Bend(source);
    }

    /**
     * Withdraws one source's contribution, leaving every other one exactly as it was.
     *
     * <p>Clearing a source nobody published is a no-op rather than an error: a teardown withdraws
     * what its body may never have got as far as placing, and making that the caller's problem would
     * mean every teardown carrying a flag saying how far it got.
     */
    public static void clear(@Nonnull ComponentAccessor<EntityStore> store, @Nullable Ref<EntityStore> ref, @Nonnull String source)
    {
        MovementOverrides.clear(store, ref, tickOf(store), source);
    }

    /**
     * Recomputes an entity's movement from whatever stands, writing nothing when nothing does.
     *
     * <p>Rarely needed — publishing and clearing already resolve. This is for the case where the
     * SETTINGS may have moved underneath the rows rather than the rows themselves changing, which is
     * what the engine's silent resets do and what {@code MovementSystems} already answers.
     */
    public static void resync(@Nonnull ComponentAccessor<EntityStore> store, @Nullable Ref<EntityStore> ref)
    {
        MovementOverrides.resync(store, ref, tickOf(store));
    }

    /** What one source currently says about one field, as a factor of its default. 1 = no opinion. */
    public static float contribution(@Nonnull ComponentAccessor<EntityStore> store, @Nullable Ref<EntityStore> ref,
                                     @Nonnull String source, @Nonnull String field)
    {
        MovementOverrides overrides = MovementOverrides.find(store, ref, tickOf(store));
        int[] fields = MovementFields.resolve(field);
        if (overrides == null || fields == null || fields.length == 0) return 1.0f;

        for (MovementOverrides.Row row : overrides.rows())
        {
            if (!row.source().equals(source)) continue;
            for (int i = 0; i < row.size(); i++)
            {
                if (row.field(i) != fields[0]) continue;
                return switch (row.mode(i))
                {
                    case MovementOverrides.PERCENT -> 1.0f + row.amount(i);
                    case MovementOverrides.MULTIPLY -> row.amount(i);
                    default -> 1.0f;
                };
            }
        }
        return 1.0f;
    }

    // ======================== THE BUILDER ========================
    /**
     * One source's whole claim, being described.
     *
     * <p>A builder rather than an overload per shape, because a claim is a LIST of statements and a
     * caller that wants three fields should not have to hand-build three parallel arrays. It is also
     * what keeps the arrays an implementation detail: nothing outside this file has to know that a
     * row is {@code int[] / byte[] / float[]}.
     *
     * <p>Not reusable. {@link #publish} hands its arrays to the row, which keeps them, so describing
     * a second bend means opening a second one.
     */
    public static final class Bend
    {
        private final String source;
        private int[] fields = new int[8];
        private byte[] modes = new byte[8];
        private float[] amounts = new float[8];
        private int count;
        private float seconds;

        private Bend(String source)
        {
            this.source = source;
        }

        /** A fraction that SUMS with every other percent — {@code 0.3} is +30%. */
        public Bend percent(@Nonnull String field, float fraction) {
            return append(field, MovementOverrides.PERCENT, fraction);
        }

        /** A factor that COMPOUNDS with every other multiply — {@code 0.3} is "a third of normal". */
        public Bend multiply(@Nonnull String field, float factor) {
            return append(field, MovementOverrides.MULTIPLY, factor);
        }

        /** Flat units of the field itself. */
        public Bend add(@Nonnull String field, float amount) {
            return append(field, MovementOverrides.ADD, amount);
        }

        /** An outright override. The only mode a boolean field accepts; non-zero is true. */
        public Bend set(@Nonnull String field, float value) {
            return append(field, MovementOverrides.SET, value);
        }

        /**
         * A clock, after which this withdraws itself.
         *
         * <p>Worth setting even when you also clear on the normal path: the clock decides how long a
         * SKIPPED withdrawal can last, and movement is the one thing a player notices immediately and
         * cannot explain. Absent or zero means it stands until something clears it.
         */
        public Bend seconds(float seconds)
        {
            this.seconds = seconds;
            return this;
        }

        /**
         * States it. Replaces whatever this source said before, then re-derives the entity's whole
         * movement from the defaults across every standing source.
         *
         * <p>A bend with nothing in it CLEARS instead, which is what makes "recompute my total and
         * publish it" a single call at the caller: a total that came out neutral withdraws rather
         * than publishing a row of ones that would keep the entity in the expiry query forever.
         */
        public void publish(@Nonnull ComponentAccessor<EntityStore> store, @Nullable Ref<EntityStore> ref)
        {
            long tick = tickOf(store);
            if (this.count == 0)
            {
                MovementOverrides.clear(store, ref, tick, this.source);
                return;
            }

            MovementOverrides.put(store, ref, tick, tpsOf(store), this.source,
                Arrays.copyOf(this.fields, this.count),
                Arrays.copyOf(this.modes, this.count),
                Arrays.copyOf(this.amounts, this.count),
                this.seconds);
        }

        /**
         * Expands one name into the fields it covers, dropping it if this engine build has no such
         * field.
         *
         * <p>Dropped rather than thrown: a caller here is Java rather than an asset, so there is no
         * load error to report against, and a movement field that vanished in a server update should
         * cost that one statement rather than every bend the module ever publishes.
         */
        private Bend append(String field, byte mode, float amount)
        {
            int[] resolved = MovementFields.resolve(field);
            if (resolved == null) return this;

            for (int index : resolved)
            {
                // A boolean has no scale and no midpoint, so multiplying or adding to one is not a
                // shade of meaning worth guessing at.
                if (MovementFields.kind(index) == MovementFields.BOOL && mode != MovementOverrides.SET) continue;

                if (this.count == this.fields.length)
                {
                    this.fields = Arrays.copyOf(this.fields, this.count * 2);
                    this.modes = Arrays.copyOf(this.modes, this.count * 2);
                    this.amounts = Arrays.copyOf(this.amounts, this.count * 2);
                }
                this.fields[this.count] = index;
                this.modes[this.count] = mode;
                this.amounts[this.count] = amount;
                this.count++;
            }
            return this;
        }
    }

    // ======================== WORLD CLOCK ========================
    private static long tickOf(@Nonnull ComponentAccessor<EntityStore> store)
    {
        World world = store.getExternalData().getWorld();
        return world != null ? world.getTick() : 0L;
    }

    private static int tpsOf(@Nonnull ComponentAccessor<EntityStore> store)
    {
        World world = store.getExternalData().getWorld();
        return world != null ? world.getTps() : 20;
    }
}
