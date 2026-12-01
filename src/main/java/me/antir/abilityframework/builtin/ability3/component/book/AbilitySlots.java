package me.antir.abilityframework.builtin.ability3.component.book;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.core.program.SlotPrograms;
import me.antir.abilityframework.builtin.ability3.data.asset.AbilityAsset;

/**
 * WHICH abilities an entity knows — the identity table, and nothing else.
 *
 * <p>Everything that used to ride beside {@code ids[]} as a parallel column (level, xp, current
 * state, unlock flags, the enable bit, cooldowns) now lives in its own id-keyed component. What is
 * left here is the one question that genuinely belongs to identity: is this ability learned, and in
 * what order was it learned. Slot INDEX survives only as presentation order for the UI walks;
 * nothing keys data off it any more, so removing a slot can no longer misattribute another
 * component's data.
 *
 * <p>Ordering is preserved on removal (slots compact down by one) because loadout bars and radial
 * pages address abilities positionally.
 */
public final class AbilitySlots implements Component<EntityStore>
{
    public static final BuilderCodec<AbilitySlots> CODEC;

    private final IdRows rows = new IdRows();

    /**
     * Interned asset-map indexes mirroring the id column, so the hot "do you know this" test is an
     * int scan rather than N case-insensitive string compares. {@link Integer#MIN_VALUE} marks an
     * id the asset map does not know yet; it is re-resolved on the next definitions recompile.
     */
    private transient int[] internedIds;

    /**
     * The programs these slots resolve to, and the dispatch masks over them. A pure cache — it sits
     * here because it is indexed by slot and sized against the id table, so it is invalidated by
     * exactly the events this component already knows about (learn, unlearn, decode).
     */
    private final transient SlotPrograms programs = new SlotPrograms();

    public static ComponentType<EntityStore, AbilitySlots> getComponentType() {
        return AbilitiesModule.abilitySlotsType();
    }

    /**
     * The resolved-program cache. Reach it through {@link AbilityBooks}, which supplies the modifier
     * ledger — the cache cannot resolve a variant without one, and the ledger is a separate
     * (usually absent) component.
     */
    public SlotPrograms programs() {
        return programs;
    }

    public int count() {
        return rows.size();
    }

    public String abilityId(int slot) {
        return rows.idAt(slot);
    }

    public String[] ids() {
        return rows.ids();
    }

    public boolean knows(String abilityId) {
        return rows.rowOf(abilityId) >= 0;
    }

    /** Presentation slot for the ability, or -1 when not learned. */
    public int slotOf(String abilityId) {
        return rows.rowOf(abilityId);
    }

    /** Interned-index variant for hot paths; -1 when not learned or the asset map is unavailable. */
    public int slotOf(int abilityIndex)
    {
        int[] interned = interned();
        if (interned == null || abilityIndex == Integer.MIN_VALUE) return -1;
        for (int slot = 0; slot < interned.length; slot++)
            if (interned[slot] == abilityIndex) return slot;

        return -1;
    }

    private int[] interned()
    {
        int[] cached = internedIds;
        int count = rows.size();
        if (cached == null || cached.length != count)
        {
            var map = AbilityAsset.getAssetMap();
            if (map == null) return null;

            cached = new int[count];
            for (int slot = 0; slot < count; slot++) cached[slot] = map.getIndex(rows.idAt(slot));
            internedIds = cached;
        }
        return cached;
    }

    /**
     * Drops both slot-indexed caches — a recompile may have loaded assets whose ids were unknown,
     * and decode replaces the id column wholesale.
     */
    public void invalidateInterned()
    {
        internedIds = null;
        programs.invalidate();
    }

    /**
     * Learns the ability.
     *
     * @return the new slot, or -1 when already known
     */
    public int learn(String abilityId)
    {
        if (rows.rowOf(abilityId) >= 0) return -1;
        int slot = rows.ensureRow(abilityId);
        invalidateInterned();
        return slot;
    }

    /**
     * Forgets the ability.
     *
     * @return the slot it occupied, or -1 when it was not known
     */
    public int unlearn(String abilityId)
    {
        int slot = rows.removeRow(abilityId);
        if (slot >= 0) invalidateInterned();
        return slot;
    }

    public boolean isEmpty() {
        return rows.size() == 0;
    }

    @Override
    public Component<EntityStore> clone()
    {
        AbilitySlots copy = new AbilitySlots();
        copy.rows.load(rows);
        return copy;
    }

    static
    {
        CODEC = BuilderCodec.builder(AbilitySlots.class, AbilitySlots::new)
            .append(new KeyedCodec<>("Ids", Codec.STRING_ARRAY), (c, v) -> c.rows.setIds(v), c -> c.rows.ids())
            .documentation("Learned ability ids, in presentation order. The identity table; all per-ability data lives in its own id-keyed component.").add()
            .afterDecode(AbilitySlots::invalidateInterned)
            .build();
    }
}
