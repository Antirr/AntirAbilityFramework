package me.antir.abilityframework.builtin.ability.components;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.ints.IntSet;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.builtin.ability.data.cooldown.CooldownKeys;
import me.antir.abilityframework.builtin.ability.data.cooldown.CooldownPool;
import me.antir.abilityframework.builtin.ability.data.SourcedRow;
import me.antir.abilityframework.data.Tags;

import javax.annotation.Nullable;

/**
 * Every cooldown an entity is running.
 *
 * <ul>
 * <li>Nothing on cooldown means no component.</li>
 * <li>Rows are keyed by name ({@link CooldownKeys}), never by loadout slot, so unslotting or
 *     reordering leaves a running cooldown untouched.</li>
 * <li>Every row with time left persists, with offline time counted against it.</li>
 * </ul>
 */
public final class AbilityCooldownsComponent implements Component<EntityStore>
{
    private static final String[] NO_NAMES = new String[0];
    private static final int[] NO_INTS = new int[0];
    private static final float[] NO_FLOATS = new float[0];

    private final CooldownPool pool = new CooldownPool();

    // Encode staging, built by the Keys getter so every column describes the same rows.
    private transient int[] savedRows = NO_INTS;
    private transient long savedAtMs;

    // Decode landing zone; drained by resolveDecoded().
    private String[] decodedKeys = NO_NAMES;
    private int[] decodedCharges = NO_INTS;
    private int[] decodedPool = NO_INTS;
    private float[] decodedDuration = NO_FLOATS;
    private float[] decodedRecover = NO_FLOATS;
    private float[] decodedLockLeft = NO_FLOATS;
    private float[] decodedRecoverLeft = NO_FLOATS;
    private long decodedSavedAtMs;

    public static ComponentType<EntityStore, AbilityCooldownsComponent> getComponentType() {
        return AbilityModule.get().getAbilityCooldownsComponentType();
    }

    public CooldownPool pool() {
        return this.pool;
    }

    // ======================== SHAPE STALENESS ========================
    // Whether the pool size and periods a row was armed with (see CooldownShapes) may be stale.
    // Transient and left at initial values by decode, so the first ask after a load reshapes.
    public static final int SHAPES_NONE = 0;
    /** Only rows whose numbers do not bake (Grade, stat, attribute) need re-reading. */
    public static final int SHAPES_LIVE = 1;
    public static final int SHAPES_ALL = 2;

    private transient boolean shapesDirty = true;
    /** The {@code AbilityModsComponent} and {@code ValueOverridesComponent} versions last settled at. */
    private transient int shapeMods = -1;
    private transient int shapeOverrides = -1;
    private transient long shapeTick = Long.MIN_VALUE;
    /** Whether any row's declaration reads something that does not bake; false makes the per-tick poll free. */
    private transient boolean anyLive;

    /** For a writer no version stamp covers (e.g. a level-up). */
    public void markShapesDirty() {
        this.shapesDirty = true;
    }

    public void setAnyLiveShape(boolean value) {
        this.anyLive = value;
    }

    /**
     * What this settle has to do, stamping the component as though it had done it.
     * {@link #SHAPES_ALL} when a component version or the dirty flag moved; {@link #SHAPES_LIVE} at
     * most once a tick while any row reads a non-baking value.
     */
    public int takeShapes(int modsVersion, int overridesVersion, long now)
    {
        if (this.shapesDirty
            || this.shapeMods != modsVersion
            || this.shapeOverrides != overridesVersion
            // A tick that went backwards (restore, other world) is unknown: re-read.
            || now < this.shapeTick)
        {
            this.shapesDirty = false;
            this.shapeMods = modsVersion;
            this.shapeOverrides = overridesVersion;
            this.shapeTick = now;
            return SHAPES_ALL;
        }

        if (!this.anyLive || now == this.shapeTick) return SHAPES_NONE;
        this.shapeTick = now;
        return SHAPES_LIVE;
    }

    // ======================== ASKING ========================
    /** A key with no row is ready. */
    public boolean ready(int keyId, long now, int tps)
    {
        int row = this.pool.rowOf(keyId);
        if (row < 0) return true;
        this.pool.refresh(row, now, tps);
        return this.pool.ready(row, now);
    }

    public long remaining(int keyId, long now, int tps)
    {
        int row = this.pool.rowOf(keyId);
        if (row < 0) return 0L;
        this.pool.refresh(row, now, tps);
        return this.pool.remaining(row, now);
    }

    /** Charges in hand, or -1 when the key has no row. */
    public int charges(int keyId, long now, int tps)
    {
        int row = this.pool.rowOf(keyId);
        if (row < 0) return -1;
        this.pool.refresh(row, now, tps);
        return this.pool.charges(row);
    }

    // ======================== SPENDING ========================
    /**
     * Arms the row with the numbers live now and spends one charge. Only
     * {@code CooldownShapes.reshape} re-reads them later.
     */
    public void spend(int keyId, int poolSize, float duration, float recover, float between,
                      @Nullable Tags gates, long now, int tps)
    {
        // A new row was never seen by the live-shape census; only the declaration can classify it.
        if (this.pool.rowOf(keyId) < 0) markShapesDirty();

        int row = this.pool.ensureRow(keyId, now);
        this.pool.refresh(row, now, tps);
        this.pool.arm(row, poolSize, duration, recover, between, gates, tps);
        this.pool.spend(row, now, tps);
    }

    /** The first tag row gating an ability with these tags, or null. Asked for every ability, cooldown or not. */
    @Nullable
    public String tagBlocked(@Nullable IntSet abilityTags, long now, int tps)
    {
        int row = this.pool.gatingRow(abilityTags, now, tps);
        return row < 0 ? null : CooldownKeys.name(this.pool.keyAt(row));
    }

    public long tagRemaining(@Nullable IntSet abilityTags, long now, int tps)
    {
        int row = this.pool.gatingRow(abilityTags, now, tps);
        return row < 0 ? 0L : this.pool.remaining(row, now);
    }

    /** Hands back spent charges; returns how many landed. */
    public int refund(int keyId, int amount, long now, int tps)
    {
        int row = this.pool.rowOf(keyId);
        if (row < 0) return 0;
        this.pool.refresh(row, now, tps);
        return this.pool.refund(row, amount, now, tps);
    }

    /** Shifts the key's deadlines; negative recovers sooner. */
    public void adjust(int keyId, long deltaTicks, long now, int tps)
    {
        int row = this.pool.rowOf(keyId);
        if (row < 0) return;
        this.pool.refresh(row, now, tps);
        this.pool.adjust(row, deltaTicks, now, tps);
    }

    /** For forgetting an ability; unslotting must not call this. */
    public void forget(int keyId) {
        this.pool.forget(keyId);
    }

    public boolean isEmpty() {
        return this.pool.size() == 0;
    }

    // ======================== PERSISTENCE ========================
    /** Called by the {@code Keys} column (encoded first); the other columns read what it staged. */
    private void snapshot()
    {
        this.savedAtMs = System.currentTimeMillis();
        int saved = this.pool.savedCount(this.savedAtMs);
        int[] rows = saved == 0 ? NO_INTS : new int[saved];
        for (int i = 0, at = 0; i < this.pool.size() && at < saved; i++)
        {
            if (this.pool.savable(i, this.savedAtMs)) rows[at++] = i;
        }
        this.savedRows = rows;
    }

    private int[] rows()
    {
        if (this.savedRows == NO_INTS && this.savedAtMs == 0L) snapshot();
        return this.savedRows;
    }

    public String[] savedKeys()
    {
        snapshot();
        String[] out = new String[this.savedRows.length];
        for (int i = 0; i < out.length; i++)
        {
            String name = CooldownKeys.name(this.pool.keyAt(this.savedRows[i]));
            out[i] = name != null ? name : "";
        }
        return out;
    }

    public int[] savedCharges()
    {
        int[] rows = rows();
        int[] out = new int[rows.length];
        // Settled reading: a row whose lockout ran out has its pool back, and saving it empty would never refill.
        for (int i = 0; i < out.length; i++) out[i] = this.pool.chargesAt(rows[i], this.savedAtMs);
        return out;
    }

    public int[] savedPool()
    {
        int[] rows = rows();
        int[] out = new int[rows.length];
        for (int i = 0; i < out.length; i++) out[i] = this.pool.max(rows[i]);
        return out;
    }

    public float[] savedDuration()
    {
        int[] rows = rows();
        float[] out = new float[rows.length];
        for (int i = 0; i < out.length; i++) out[i] = this.pool.durationSeconds(rows[i]);
        return out;
    }

    public float[] savedRecover()
    {
        int[] rows = rows();
        float[] out = new float[rows.length];
        for (int i = 0; i < out.length; i++) out[i] = this.pool.recoverSeconds(rows[i]);
        return out;
    }

    public float[] savedLockLeft()
    {
        int[] rows = rows();
        float[] out = new float[rows.length];
        for (int i = 0; i < out.length; i++) out[i] = this.pool.lockLeftSeconds(rows[i], this.savedAtMs);
        return out;
    }

    public float[] savedRecoverLeft()
    {
        int[] rows = rows();
        float[] out = new float[rows.length];
        for (int i = 0; i < out.length; i++) out[i] = this.pool.recoverLeftSeconds(rows[i], this.savedAtMs);
        return out;
    }

    public long savedAt() {
        rows();
        return this.savedAtMs;
    }

    public void setSavedKeys(String[] value) {
        this.decodedKeys = value != null ? value : NO_NAMES;
    }

    public void setSavedCharges(int[] value) {
        this.decodedCharges = value != null ? value : NO_INTS;
    }

    public void setSavedPool(int[] value) {
        this.decodedPool = value != null ? value : NO_INTS;
    }

    public void setSavedDuration(float[] value) {
        this.decodedDuration = value != null ? value : NO_FLOATS;
    }

    public void setSavedRecover(float[] value) {
        this.decodedRecover = value != null ? value : NO_FLOATS;
    }

    public void setSavedLockLeft(float[] value) {
        this.decodedLockLeft = value != null ? value : NO_FLOATS;
    }

    public void setSavedRecoverLeft(float[] value) {
        this.decodedRecoverLeft = value != null ? value : NO_FLOATS;
    }

    public void setSavedAt(long value) {
        this.decodedSavedAtMs = value;
    }

    /** Rebuilds the rows aged by time offline; rows keep leftover seconds until the first tick-aware read. */
    public void resolveDecoded()
    {
        int length = this.decodedKeys.length;
        if (length == 0) return;

        float offline = SourcedRow.offlineSeconds(this.decodedSavedAtMs);

        for (int i = 0; i < length; i++)
        {
            this.pool.load(CooldownKeys.resolve(this.decodedKeys[i]), this.decodedKeys[i],
                at(this.decodedCharges, i), at(this.decodedPool, i),
                at(this.decodedDuration, i), at(this.decodedRecover, i),
                at(this.decodedLockLeft, i), at(this.decodedRecoverLeft, i), offline);
        }

        this.decodedKeys = NO_NAMES;
        this.decodedCharges = NO_INTS;
        this.decodedPool = NO_INTS;
        this.decodedDuration = NO_FLOATS;
        this.decodedRecover = NO_FLOATS;
        this.decodedLockLeft = NO_FLOATS;
        this.decodedRecoverLeft = NO_FLOATS;
    }

    private static int at(int[] values, int index) {
        return index < values.length ? values[index] : 0;
    }

    private static float at(float[] values, int index) {
        return index < values.length ? values[index] : 0.0f;
    }

    public static final BuilderCodec<AbilityCooldownsComponent> CODEC =
        BuilderCodec.builder(AbilityCooldownsComponent.class, AbilityCooldownsComponent::new)
            // Keys must be first: encoding it samples the clock and stages the rows.
            .append(new KeyedCodec<>("Keys", Codec.STRING_ARRAY),
                AbilityCooldownsComponent::setSavedKeys, AbilityCooldownsComponent::savedKeys)
            .documentation("Cooldown keys with something still running: an ability id, an id/Move, or an @Group.").add()
            .append(new KeyedCodec<>("Charges", Codec.INT_ARRAY),
                AbilityCooldownsComponent::setSavedCharges, AbilityCooldownsComponent::savedCharges)
            .documentation("Charges in hand per key.").add()
            .append(new KeyedCodec<>("Pool", Codec.INT_ARRAY),
                AbilityCooldownsComponent::setSavedPool, AbilityCooldownsComponent::savedPool)
            .documentation("Pool size per key, as it was when the row was armed.").add()
            .append(new KeyedCodec<>("Duration", Codec.FLOAT_ARRAY),
                AbilityCooldownsComponent::setSavedDuration, AbilityCooldownsComponent::savedDuration)
            .documentation("The main cooldown in seconds, as armed — a recovery must not be reshaped by a level-up.").add()
            .append(new KeyedCodec<>("Recover", Codec.FLOAT_ARRAY),
                AbilityCooldownsComponent::setSavedRecover, AbilityCooldownsComponent::savedRecover)
            .documentation("Seconds per trickled charge, as armed.").add()
            .append(new KeyedCodec<>("LockLeft", Codec.FLOAT_ARRAY),
                AbilityCooldownsComponent::setSavedLockLeft, AbilityCooldownsComponent::savedLockLeft)
            .documentation("Seconds left on the main lockout at the moment of the save.").add()
            .append(new KeyedCodec<>("RecoverLeft", Codec.FLOAT_ARRAY),
                AbilityCooldownsComponent::setSavedRecoverLeft, AbilityCooldownsComponent::savedRecoverLeft)
            .documentation("Seconds to the next trickled charge at the moment of the save.").add()
            // A scalar: a long array's zeroes get minimized to int32 on disk and strict decode rejects them.
            .append(new KeyedCodec<>("SavedAt", Codec.LONG),
                AbilityCooldownsComponent::setSavedAt, AbilityCooldownsComponent::savedAt)
            .documentation("Wall clock at the save, so time spent offline counts against every row.").add()
            .afterDecode(AbilityCooldownsComponent::resolveDecoded)
            .build();

    @Override
    public Component<EntityStore> clone()
    {
        AbilityCooldownsComponent copy = new AbilityCooldownsComponent();
        copy.pool.copyFrom(this.pool);
        return copy;
    }
}
