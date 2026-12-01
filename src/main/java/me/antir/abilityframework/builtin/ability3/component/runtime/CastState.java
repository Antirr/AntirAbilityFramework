package me.antir.abilityframework.builtin.ability3.component.runtime;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.core.cast.Cast;
import me.antir.abilityframework.builtin.ability3.core.runner.Lanes;

/**
 * The casts in flight on one entity (cast-lifecycle-refactor step 4) — caster-side,
 * lane-taking work. Same shape as {@code Runners}: a small inline array, present ONLY while
 * something is running, so archetype membership IS the "is this entity casting?" filter and an
 * idle entity costs zero bytes and zero cycles.
 *
 * <p>The split from {@code Runners} is the refactor's central move. {@code Runners} keeps what
 * runners were originally for — detached, driver-dispatched installs on any entity, never
 * lane-taking, never persistent. Everything the caster is DOING lives here, described by one
 * fact (segment, until when) instead of eight parallel mechanisms.
 *
 * <p>Non-persistent for now, exactly like {@code Runners} (design 13.5, relog clears combat
 * state); persisting flagged entries is the next step, and until then a wind-up must not be
 * able to survive a logout.
 */
public class CastState implements Component<EntityStore>
{
    private static final Cast[] EMPTY = new Cast[0];

    private Cast[] casts = EMPTY;
    private int count;
    private int nextId = 1;

    // ---- buffered press (design 5.3 Queue): one slot, last press wins ----
    // Moved here from Runners with the extraction. Currently unreachable — the QUEUE verdict
    // came from the LaneMatrix, which step 3 deleted — and re-armed as a per-move opt-in later
    // in the sequence. Kept rather than re-derived so the wiring survives the gap.
    private String queuedAbility = "";
    /** Encoded moveRef (authored index / -(stage+1) for timeline). */
    private int queuedMoveRef;
    private int queuedOrdinal = -1;
    private float queuedChargeSeconds = -1.0f;
    private boolean queuedForced;
    private long queuedExpiryTick;

    public static ComponentType<EntityStore, CastState> getComponentType() {
        return AbilitiesModule.castStateType();
    }

    public int count() {
        return count;
    }

    public Cast at(int index) {
        return casts[index];
    }

    /** Adds a cast, stamping its owner-scoped id. */
    public void add(Cast cast)
    {
        if (count == casts.length) casts = java.util.Arrays.copyOf(casts, Math.max(2, count * 2));
        cast.id = nextId++;
        casts[count++] = cast;
    }

    /** The live cast with this id, or null (stale handles fizzle here). */
    public Cast byId(int id)
    {
        for (int i = 0; i < count; i++)
            if (casts[i].id == id) return casts[i];
        return null;
    }

    /**
     * The cast occupying a lane, or null. One entry per lane per entity (design 5.1.2); ending
     * casts are semantically gone and never returned.
     */
    public Cast inLane(int lane)
    {
        if (lane == Lanes.NONE) return null;
        for (int i = 0; i < count; i++)
            if (casts[i].lane == lane && !casts[i].isEnding()) return casts[i];
        return null;
    }

    public boolean laneOccupied(int lane) {
        return inLane(lane) != null;
    }

    /** Whether any live cast is sustaining a channel segment right now. */
    public boolean isChanneling()
    {
        for (int i = 0; i < count; i++)
            if (!casts[i].isEnding() && casts[i].isChanneling()) return true;
        return false;
    }

    /** Buffers a press rejected for a busy lane; the previous buffer is overwritten. */
    public void queuePress(String abilityId, int moveRef, int ordinal, float chargeSeconds, boolean forced, long expiryTick)
    {
        queuedAbility = abilityId;
        queuedMoveRef = moveRef;
        queuedOrdinal = ordinal;
        queuedChargeSeconds = chargeSeconds;
        queuedForced = forced;
        queuedExpiryTick = expiryTick;
    }

    public boolean hasQueuedPress(long tick) {
        return !queuedAbility.isEmpty() && tick <= queuedExpiryTick;
    }

    public void clearQueuedPress()
    {
        queuedAbility = "";
    }

    public String queuedAbility() {
        return queuedAbility;
    }

    public int queuedMoveRef() {
        return queuedMoveRef;
    }

    public int queuedOrdinal() {
        return queuedOrdinal;
    }

    public float queuedChargeSeconds() {
        return queuedChargeSeconds;
    }

    public boolean queuedForced() {
        return queuedForced;
    }

    /** Swap-removes the cast (order is not semantic). @return false when not present. */
    public boolean remove(Cast cast)
    {
        for (int i = 0; i < count; i++)
        {
            if (casts[i] == cast)
            {
                casts[i] = casts[--count];
                casts[count] = null;
                return true;
            }
        }
        return false;
    }

    public boolean isEmpty() {
        return count == 0 && restoreAbilities.length == 0;
    }

    /** Whether any live cast is flagged persistent — i.e. this component has something to save. */
    public boolean hasPersistent()
    {
        for (int i = 0; i < count; i++)
            if (casts[i].persistent) return true;
        return false;
    }

    // ==================== persistence ====================
    // What ActiveChannels used to be, with the parallel ledger gone: the LIVE entry IS the record.
    // A stance is saved because it is running, and it stops being saved because it stopped — no
    // put/remove pair to keep in step with the runner, and no way for the two to disagree.
    //
    // Only entries flagged Persistent are written. Everything else — every move timeline, every
    // wind-up, every grip — is session-local by default (design 13.5), which is the property that
    // had to survive giving this component a codec at all.
    //
    // On DECODE the records land in the restore arrays rather than in `casts`: a half-formed entry
    // with no resolved program must never be visible to the tick system. RestoreSystem drains them
    // one tick after the owner joins.

    private static final String[] NO_STRINGS = new String[0];
    private static final int[] NO_INTS = new int[0];

    private String[] restoreAbilities = NO_STRINGS;
    private String[] restoreLanes = NO_STRINGS;
    private int[] restoreOrdinals = NO_INTS;
    private int[] restoreLevels = NO_INTS;
    private int[] restoreSlots = NO_INTS;
    /** Ticks left on a finite channel; 0 = endless, which is every toggle. */
    private int[] restoreRemaining = NO_INTS;

    public int restoreCount() {
        return restoreAbilities.length;
    }

    public String restoreAbility(int index) {
        return restoreAbilities[index];
    }

    public String restoreLane(int index) {
        return restoreLanes[index];
    }

    public int restoreOrdinal(int index) {
        return restoreOrdinals[index];
    }

    public int restoreLevel(int index) {
        return restoreLevels[index];
    }

    public int restoreSlot(int index) {
        return restoreSlots[index];
    }

    public int restoreRemainingTicks(int index) {
        return restoreRemaining[index];
    }

    /** Drops every pending restore — the RestoreSystem's one-shot drain. */
    public void clearRestores()
    {
        restoreAbilities = NO_STRINGS;
        restoreLanes = NO_STRINGS;
        restoreOrdinals = NO_INTS;
        restoreLevels = NO_INTS;
        restoreSlots = NO_INTS;
        restoreRemaining = NO_INTS;
    }

    /**
     * Stamps each persistent cast's remaining ticks, so a stance saved with 12 seconds left comes
     * back with 12 rather than its full window and offline time never counts against it. Called
     * when the owner unloads (and refreshed on each pulse, so a hard kill is nearly as faithful).
     */
    public void stampRemaining(long tick)
    {
        for (int i = 0; i < count; i++)
            casts[i].refreshSavedRemaining(tick);
    }

    // ---- codec seam: six independent projections over the live persistent entries. Independent
    // rather than one cached snapshot on purpose — each is a loop over at most a handful of
    // entries, and nothing then depends on the order the codec happens to read its fields in.
    public String[] savedAbilities()
    {
        String[] out = new String[persistentCount()];
        int at = 0;
        for (int i = 0; i < count; i++)
            if (casts[i].persistent) out[at++] = casts[i].program != null ? casts[i].program.id : "";
        return out;
    }

    public String[] savedLanes()
    {
        String[] out = new String[persistentCount()];
        int at = 0;
        for (int i = 0; i < count; i++)
            // "" for no lane, which is the common case and a real address — not a missing one.
            if (casts[i].persistent) out[at++] = casts[i].lane == Lanes.NONE ? "" : Lanes.name(casts[i].lane);
        return out;
    }

    public int[] savedOrdinals()
    {
        int[] out = new int[persistentCount()];
        int at = 0;
        for (int i = 0; i < count; i++)
            if (casts[i].persistent) out[at++] = casts[i].restoreOrdinal;
        return out;
    }

    public int[] savedLevels()
    {
        int[] out = new int[persistentCount()];
        int at = 0;
        for (int i = 0; i < count; i++)
            if (casts[i].persistent) out[at++] = Math.max(1, casts[i].level);
        return out;
    }

    public int[] savedSlots()
    {
        int[] out = new int[persistentCount()];
        int at = 0;
        for (int i = 0; i < count; i++)
            if (casts[i].persistent) out[at++] = casts[i].slot;
        return out;
    }

    public int[] savedRemaining()
    {
        int[] out = new int[persistentCount()];
        int at = 0;
        for (int i = 0; i < count; i++)
            if (casts[i].persistent) out[at++] = Math.max(0, casts[i].savedRemainingTicks);
        return out;
    }

    private int persistentCount()
    {
        int n = 0;
        for (int i = 0; i < count; i++)
            if (casts[i].persistent) n++;
        return n;
    }

    public void setSavedAbilities(String[] value) {
        restoreAbilities = value != null ? value : NO_STRINGS;
    }

    public void setSavedLanes(String[] value) {
        restoreLanes = value != null ? value : NO_STRINGS;
    }

    public void setSavedOrdinals(int[] value) {
        restoreOrdinals = value != null ? value : NO_INTS;
    }

    public void setSavedLevels(int[] value) {
        restoreLevels = value != null ? value : NO_INTS;
    }

    public void setSavedSlots(int[] value) {
        restoreSlots = value != null ? value : NO_INTS;
    }

    public void setSavedRemaining(int[] value) {
        restoreRemaining = value != null ? value : NO_INTS;
    }

    /** Trues up the parallel restore arrays after a decode. */
    public void normalizeRestores()
    {
        int n = restoreAbilities.length;
        restoreLanes = fit(restoreLanes, n);
        restoreOrdinals = fit(restoreOrdinals, n);
        restoreLevels = fit(restoreLevels, n);
        restoreSlots = fit(restoreSlots, n);
        restoreRemaining = fit(restoreRemaining, n);
        // A level of 0 is a corrupt or pre-versioning record, not a real level; 1 is the floor
        // everywhere else on the cast path.
        for (int i = 0; i < n; i++)
            if (restoreLevels[i] < 1) restoreLevels[i] = 1;
    }

    private static String[] fit(String[] array, int length)
    {
        if (array != null && array.length == length) return array;
        String[] next = new String[length];
        java.util.Arrays.fill(next, "");
        if (array != null) System.arraycopy(array, 0, next, 0, Math.min(array.length, length));
        return next;
    }

    private static int[] fit(int[] array, int length)
    {
        if (array != null && array.length == length) return array;
        int[] next = new int[length];
        if (array != null) System.arraycopy(array, 0, next, 0, Math.min(array.length, length));
        return next;
    }

    public static final BuilderCodec<CastState> CODEC = BuilderCodec.builder(CastState.class, CastState::new)
        .append(new KeyedCodec<>("Abilities", Codec.STRING_ARRAY), CastState::setSavedAbilities, CastState::savedAbilities).add()
        .append(new KeyedCodec<>("Lanes", Codec.STRING_ARRAY), CastState::setSavedLanes, CastState::savedLanes).add()
        .append(new KeyedCodec<>("Ordinals", Codec.INT_ARRAY), CastState::setSavedOrdinals, CastState::savedOrdinals).add()
        .append(new KeyedCodec<>("Levels", Codec.INT_ARRAY), CastState::setSavedLevels, CastState::savedLevels).add()
        .append(new KeyedCodec<>("Slots", Codec.INT_ARRAY), CastState::setSavedSlots, CastState::savedSlots).add()
        .append(new KeyedCodec<>("RemainingTicks", Codec.INT_ARRAY), CastState::setSavedRemaining, CastState::savedRemaining).add()
        .afterDecode(CastState::normalizeRestores)
        .build();

    @Override
    public Component<EntityStore> clone()
    {
        CastState copy = new CastState();
        copy.nextId = nextId;
        copy.count = count;
        copy.casts = count == 0 ? EMPTY : new Cast[count];
        for (int i = 0; i < count; i++)
            copy.casts[i] = casts[i].copy();
        copy.queuedAbility = queuedAbility;
        copy.queuedMoveRef = queuedMoveRef;
        copy.queuedOrdinal = queuedOrdinal;
        copy.queuedChargeSeconds = queuedChargeSeconds;
        copy.queuedForced = queuedForced;
        copy.queuedExpiryTick = queuedExpiryTick;
        copy.restoreAbilities = restoreAbilities.clone();
        copy.restoreLanes = restoreLanes.clone();
        copy.restoreOrdinals = restoreOrdinals.clone();
        copy.restoreLevels = restoreLevels.clone();
        copy.restoreSlots = restoreSlots.clone();
        copy.restoreRemaining = restoreRemaining.clone();
        return copy;
    }
}
