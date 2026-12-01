package me.antir.abilityframework.components;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.MovementSettings;
import com.hypixel.hytale.server.core.entity.entities.player.movement.MovementManager;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.AbilityFrameworkPlugin;
import me.antir.abilityframework.components.PendingAttach;
import me.antir.abilityframework.data.movement.MovementFields;

import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * Everything currently bending one entity's {@link MovementSettings}, and the single place those
 * settings are written from.
 *
 * <h2>Why there has to be exactly one writer</h2>
 * {@code MovementSettings} is a flat struct of sixty mutable floats with no notion of who put a
 * number there. Two features writing it independently cannot both be right: each has to either
 * remember the delta it applied — which goes stale the moment the engine resets the struct, and it
 * does, on three separate paths that announce nothing — or re-derive its own fields from the
 * defaults, which wipes the other's. A charge that halves your speed and an attribute that raises it
 * are exactly that pair, so the fix is not to make them cooperate but to stop either of them
 * writing: they publish ROWS here, and this re-derives the whole answer from the defaults.
 *
 * <p>That is what makes {@link #resync} always correct to call. Nothing is remembered except which
 * fields were last touched, and that is remembered only so the ones no row covers any more can be
 * put back where the engine left them instead of being left at their last override.
 *
 * <h2>Composition</h2>
 * For each field, in this order:
 * <pre>
 * value = (any Set, else the engine's default)
 *       * (1 + sum of every Percent)
 *       * product of every Multiply
 *       + sum of every Add
 * </pre>
 *
 * <p>Percents SUM and multiplies COMPOUND, and that difference is the whole reason both exist — see
 * {@link #PERCENT} and {@link #MULTIPLY}. Within each mode the operation commutes, so row order
 * never matters; the exception is {@code Set}, where the last row wins, and which is the blunt
 * instrument of the four.
 *
 * <p><b>Nothing accumulates.</b> Every resolve recomputes from the defaults across ALL standing
 * rows, so a row going away leaves exactly the answer the remaining rows describe. There is no delta
 * to unwind, no order in which rows must be removed, and no way for one publisher's withdrawal to
 * take another's contribution with it.
 *
 * <p>The result is floored at zero. A negative multiplier does not mean "slower", it means walking
 * backwards and jumping into the ground, and an author who wrote {@code Speed: -0.5} meant the
 * former. Non-finite results are dropped back to the default outright — the packet writer calls
 * {@code requireFinite} and would take the connection down with it.
 *
 * <h2>Never persisted</h2>
 * A row here describes something in flight: a charge being held, a stance, an attribute total that
 * is itself re-derived on login. The engine rebuilds the live settings from config on every entity
 * add anyway, so a persisted row would restore a bend on top of a struct that had already forgotten
 * it. Whatever owns a row re-publishes it — see the resync systems, which do exactly that for the
 * engine's own resets.
 */
public final class MovementOverrides implements Component<EntityStore>
{
    /**
     * Multiply by the amount, COMPOUNDING with every other multiply.
     *
     * <p>What a restriction wants. A charge that says "you move at 30% while holding this" means it
     * whatever else is going on, and compounding is the only composition that keeps that true — under
     * {@link #PERCENT} a large enough haste would cancel the slow outright and the charge would have
     * been silently overruled by something that never heard of it.
     */
    public static final byte MULTIPLY = 0;
    /**
     * A FRACTION that sums with every other percent before being applied once.
     *
     * <p>What a bonus wants, and the reason this mode exists at all: +30% from an attribute and +50%
     * from a buff is +80%, not +95%. Two sources that are conceptually the same kind of thing should
     * add up, and players read them that way. {@code 0.3} means +30%; {@code -0.5} means half speed.
     */
    public static final byte PERCENT = 1;
    /** Add the amount to the value in the field's own units — blocks per second, not a fraction. */
    public static final byte ADD = 2;
    /** Replace the default outright. The only mode a boolean field accepts. */
    public static final byte SET = 3;

    private static final Row[] NO_ROWS = new Row[0];
    private static final int[] NO_INTS = new int[0];

    /**
     * One contributor's whole claim on movement — every field it bends, in one row, under one name.
     *
     * <p>Immutable, so re-publishing is one allocation and no bookkeeping, and a row replaced under
     * the same source cannot half-apply.
     */
    public static final class Row
    {
        private final String source;
        private final int[] fields;
        private final byte[] modes;
        private final float[] amounts;
        /** World tick this row dies on, or 0 for a row only its owner can lift. */
        private final long until;

        Row(String source, int[] fields, byte[] modes, float[] amounts, long until)
        {
            this.source = source;
            this.fields = fields;
            this.modes = modes;
            this.amounts = amounts;
            this.until = until;
        }

        public String source() {
            return this.source;
        }

        public long until() {
            return this.until;
        }

        public int size() {
            return this.fields.length;
        }

        public int field(int i) {
            return this.fields[i];
        }

        public byte mode(int i) {
            return this.modes[i];
        }

        public float amount(int i) {
            return this.amounts[i];
        }
    }

    private Row[] rows = NO_ROWS;
    /**
     * The fields the last resolve wrote.
     *
     * <p>The only state this class keeps, and it keeps it for one reason: a field that WAS covered
     * and now is not has to be put back to its default, and the defaults are the engine's — asking
     * "what did I last touch" is the only way to know which of sixty fields to restore without
     * rewriting all sixty and clobbering anything the engine itself set outside this table.
     */
    private int[] touched = NO_INTS;

    @Nullable
    public static ComponentType<EntityStore, MovementOverrides> getComponentType() {
        return AbilityFrameworkPlugin.movementOverridesType();
    }

    // ======================== PUBLISHING ========================
    /**
     * States one contributor's claim and re-derives the settings.
     *
     * <p>Replaces whatever stood under the same {@code source}, so re-publishing every tick from a
     * channel's pulse is legal and costs nothing but the row: there is no depth to count and no
     * matching lift to owe.
     *
     * @param seconds how long the row lives, or 0 for one only a {@link #clear} lifts
     */
    public static void put(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref, long tick, int tps,
                           String source, int[] fields, byte[] modes, float[] amounts, float seconds)
    {
        ComponentType<EntityStore, MovementOverrides> type = getComponentType();
        if (type == null || ref == null || !ref.isValid() || fields.length == 0) return;

        MovementOverrides overrides = PendingAttach.attach(access, ref, type, MovementOverrides::new, tick);
        if (overrides == null) return;

        long until = seconds > 0.0f ? tick + Math.max(1L, (long) (seconds * tps)) : 0L;
        overrides.replace(new Row(source, fields, modes, amounts, until));
        overrides.apply(access, ref, tick);
    }

    /**
     * Lifts one contributor's claim and re-derives the settings.
     *
     * <p>Lifting a source nobody published is a no-op rather than an error: an ability's teardown
     * lifts what its body may never have placed, and making that the caller's problem would mean
     * every teardown carrying a flag saying whether it got that far.
     */
    public static void clear(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref, long tick, String source)
    {
        MovementOverrides overrides = find(access, ref, tick);
        if (overrides == null || !overrides.remove(source)) return;
        overrides.apply(access, ref, tick);
    }

    /**
     * Re-derives the settings from whatever rows stand, writing nothing when nothing does.
     *
     * <p>What the engine's resets are answered with. Idempotent and cheap enough to call on any
     * suspicion — it pushes a packet only when a field actually moved.
     */
    public static void resync(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref, long tick)
    {
        MovementOverrides overrides = find(access, ref, tick);
        if (overrides != null) overrides.apply(access, ref, tick);
    }

    /** The table on an entity, including one attached earlier THIS tick, or null when it has none. */
    @Nullable
    public static MovementOverrides find(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref, long tick)
    {
        ComponentType<EntityStore, MovementOverrides> type = getComponentType();
        if (type == null || ref == null || !ref.isValid()) return null;
        return PendingAttach.find(access, ref, type, tick);
    }

    // ======================== ROWS ========================
    private void replace(Row row)
    {
        for (int i = 0; i < this.rows.length; i++)
        {
            if (this.rows[i].source.equals(row.source))
            {
                this.rows = this.rows.clone();
                this.rows[i] = row;
                return;
            }
        }

        Row[] grown = Arrays.copyOf(this.rows, this.rows.length + 1);
        grown[this.rows.length] = row;
        this.rows = grown;
    }

    /** True when a row was actually removed. */
    private boolean remove(String source)
    {
        for (int i = 0; i < this.rows.length; i++)
        {
            if (!this.rows[i].source.equals(source)) continue;

            Row[] shrunk = new Row[this.rows.length - 1];
            System.arraycopy(this.rows, 0, shrunk, 0, i);
            System.arraycopy(this.rows, i + 1, shrunk, i, shrunk.length - i);
            this.rows = shrunk;
            return true;
        }
        return false;
    }

    /** Drops every row whose clock has run out. True when any did. */
    public boolean expire(long tick)
    {
        int alive = 0;
        for (Row row : this.rows)
        {
            if (row.until == 0L || tick < row.until) alive++;
        }
        if (alive == this.rows.length) return false;

        Row[] kept = new Row[alive];
        int at = 0;
        for (Row row : this.rows)
        {
            if (row.until == 0L || tick < row.until) kept[at++] = row;
        }
        this.rows = kept;
        return true;
    }

    /** Nothing is bending movement — but a field may still be waiting to be put back. */
    public boolean isEmpty() {
        return this.rows.length == 0;
    }

    /**
     * True once every field this ever touched is back at its default — the record is inert.
     *
     * <p>Inert, and deliberately still attached: see {@code MovementSystems.Expire} for why dropping
     * it would be a stuck-bend race rather than a saving.
     */
    public boolean isSettled() {
        return this.rows.length == 0 && this.touched.length == 0;
    }

    public Row[] rows() {
        return this.rows;
    }

    // ======================== RESOLVING ========================
    /**
     * Writes the whole answer into the entity's live settings and pushes it if anything moved.
     *
     * <p>Absolute, never incremental: every field any row covers, and every field the LAST resolve
     * covered, is recomputed from the engine's defaults. That is what makes this safe to run after
     * one of the engine's silent resets — the reset put the defaults back, and re-deriving from the
     * defaults is what this does anyway.
     */
    public void apply(ComponentAccessor<EntityStore> access, @Nullable Ref<EntityStore> ref, long tick)
    {
        if (ref == null || !ref.isValid()) return;

        MovementManager manager = access.getComponent(ref, MovementManager.getComponentType());
        if (manager == null) return;

        MovementSettings settings = manager.getSettings();
        MovementSettings defaults = manager.getDefaultSettings();
        if (settings == null || defaults == null) return;

        // No packet handler is no player, and a movement setting nobody is told about does nothing:
        // the client owns the simulation these numbers drive. An NPC is slowed by other means.
        PlayerRef playerRef = access.getComponent(ref, PlayerRef.getComponentType());
        if (playerRef == null) return;

        expire(tick);

        int width = MovementFields.count();
        float[] multiply = new float[width];
        float[] percent = new float[width];
        float[] add = new float[width];
        float[] set = new float[width];
        boolean[] hasSet = new boolean[width];
        Arrays.fill(multiply, 1.0f);

        for (Row row : this.rows)
        {
            for (int i = 0; i < row.fields.length; i++)
            {
                int field = row.fields[i];
                float amount = row.amounts[i];
                switch (row.modes[i])
                {
                    case PERCENT -> percent[field] += amount;
                    case ADD -> add[field] += amount;
                    case SET ->
                    {
                        set[field] = amount;
                        hasSet[field] = true;
                    }
                    default -> multiply[field] *= amount;
                }
            }
        }

        int[] nowTouched = new int[width];
        int touchedCount = 0;
        boolean changed = false;

        for (int field = 0; field < width; field++)
        {
            boolean covered = hasSet[field] || multiply[field] != 1.0f || percent[field] != 0.0f || add[field] != 0.0f;
            // A field nobody covers is only interesting if this class was the one that moved it.
            if (!covered && !wasTouched(field)) continue;

            float base = MovementFields.get(defaults, field);
            float value = base;
            if (covered)
            {
                if (hasSet[field]) value = set[field];
                value = value * (1.0f + percent[field]) * multiply[field] + add[field];
                if (!Float.isFinite(value)) value = base;
                else if (value < 0.0f) value = 0.0f;
            }

            if (MovementFields.get(settings, field) != value)
            {
                MovementFields.set(settings, field, value);
                changed = true;
            }
            if (covered) nowTouched[touchedCount++] = field;
        }

        this.touched = touchedCount == 0 ? NO_INTS : Arrays.copyOf(nowTouched, touchedCount);

        if (changed) manager.update(playerRef.getPacketHandler());
    }

    private boolean wasTouched(int field)
    {
        for (int touchedField : this.touched)
        {
            if (touchedField == field) return true;
        }
        return false;
    }

    @Override
    public Component<EntityStore> clone()
    {
        MovementOverrides copy = new MovementOverrides();
        copy.rows = this.rows.length == 0 ? NO_ROWS : this.rows.clone();
        copy.touched = this.touched.length == 0 ? NO_INTS : this.touched.clone();
        return copy;
    }
}
