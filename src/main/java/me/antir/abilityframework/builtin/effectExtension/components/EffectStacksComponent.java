package me.antir.abilityframework.builtin.effectExtension.components;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.asset.type.entityeffect.config.EntityEffect;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2LongMap;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import me.antir.abilityframework.builtin.effectExtension.EffectExtensionsModule;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;

/**
 * Per-entity stack counts for effects, keyed by {@code (effectIndex, slot)}.
 *
 * <p>Exists because {@code ActiveEntityEffect} has nowhere to put a count and
 * {@code EffectControllerComponent} keys its map by effect index alone — one application per effect
 * id per entity, no amplifier. Stacks therefore have to live outside the engine's effect state
 * entirely.
 *
 * <p>{@code slot} is an opaque caller-defined int (0 when the caller doesn't care). It lets one
 * effect accumulate independent counts against several sub-targets on the same entity; this class
 * never interprets it.
 *
 * <p><b>Persisted.</b> Counts survive a restart, because some stack meters are not transient combat
 * state — Reverse Technique burnout is wear the sorcerer carries, and a relog that wiped it
 * would be a free reset of the only thing limiting the technique. Decay still ages stacks off, so a
 * long absence returns a rested caster; what persists is the position on the meter, not immunity to
 * it.
 *
 * <p>Two things make that persistence safe, and both are why this can't be a plain field dump:
 * <ul>
 *   <li>{@code effectIndex} is an ASSET-MAP index, assigned by load order. Writing it to disk would
 *       silently rebind stacks to whatever effect happens to hold that index next boot, so the codec
 *       stores the effect's string id and re-resolves it on load. An id that no longer names an asset
 *       drops its entry — the effect was deleted, so its stacks are meaningless.</li>
 *   <li>{@code decayAt} is an absolute world tick, which does not mean the same thing across a
 *       restart. The codec stores the REMAINING ticks instead and {@link #rebase(long)} converts back
 *       to absolute on the first sweep after load. {@link #stampTick(long)} keeps the reference point
 *       fresh so the encode side has something to subtract from.</li>
 * </ul>
 */
public class EffectStacksComponent implements Component<EntityStore>
{
    /** Separates effect id from slot, and count from remaining ticks, in the serialized form. */
    private static final char FIELD = '#';

    public static final BuilderCodec<EffectStacksComponent> CODEC;

    /** Packed {@code (effectIndex, slot)} → current stack count. */
    private final Long2IntMap counts = new Long2IntOpenHashMap();
    /** Packed {@code (effectIndex, slot)} → world tick at which the next stack falls off. */
    private final Long2LongMap decayAt = new Long2LongOpenHashMap();

    /**
     * Last world tick this component was seen at, so {@link #CODEC} can turn absolute deadlines back
     * into remaining ticks without a store. Stamped by the decay sweep and by stack writes, so it is
     * never more than one sweep period stale — irrelevant against decay periods measured in seconds.
     */
    private transient long lastKnownTick;
    /** Set by decode: {@link #decayAt} currently holds REMAINING ticks, not absolute deadlines. */
    private transient boolean pendingRebase;

    public EffectStacksComponent()
    {
        counts.defaultReturnValue(0);
        decayAt.defaultReturnValue(0L);
    }

    /**
     * Converts freshly-decoded relative deadlines into absolute world ticks. A no-op unless this
     * component came off disk, so callers can invoke it unconditionally on their tick path.
     */
    public void rebase(long now)
    {
        if (!pendingRebase) return;
        pendingRebase = false;
        lastKnownTick = now;

        for (Long2LongMap.Entry entry : decayAt.long2LongEntrySet())
        {
            entry.setValue(now + Math.max(0L, entry.getLongValue()));
        }
    }

    /** Records the current world tick as the reference point for the next encode. */
    public void stampTick(long now)
    {
        lastKnownTick = now;
    }

    public static ComponentType<EntityStore, EffectStacksComponent> getComponentType() {
        return EffectExtensionsModule.getEffectStacksType();
    }

    /** Packs an effect index and an opaque slot into one map key. */
    public static long key(int effectIndex, int slot) {
        return ((long) effectIndex << 32) | (slot & 0xFFFFFFFFL);
    }

    public static int effectIndexOf(long key) {
        return (int) (key >> 32);
    }

    public static int slotOf(long key) {
        return (int) key;
    }

    public int get(int effectIndex, int slot) {
        return counts.get(key(effectIndex, slot));
    }

    /** Sets the count for a slot, dropping the entry entirely at zero so the map stays small. */
    public void set(int effectIndex, int slot, int count)
    {
        long k = key(effectIndex, slot);
        if (count <= 0)
        {
            counts.remove(k);
            decayAt.remove(k);
        }
        else
        {
            counts.put(k, count);
        }
    }

    /** The world tick at which this slot next loses a stack; 0 when it never decays. */
    public long getDecayAt(int effectIndex, int slot) {
        return decayAt.get(key(effectIndex, slot));
    }

    public void setDecayAt(int effectIndex, int slot, long tick) {
        decayAt.put(key(effectIndex, slot), tick);
    }

    /** Drops every slot belonging to one effect — used when the effect is removed or triggers. */
    public void clearEffect(int effectIndex)
    {
        LongIterator it = counts.keySet().iterator();
        while (it.hasNext())
        {
            long k = it.nextLong();
            if (effectIndexOf(k) == effectIndex)
            {
                it.remove();
                decayAt.remove(k);
            }
        }
    }

    public void clearAll()
    {
        counts.clear();
        decayAt.clear();
    }

    public boolean isEmpty() {
        return counts.isEmpty();
    }

    /** Live view of every populated {@code (effectIndex, slot)} key — for the decay sweep. */
    @Nonnull
    public Long2IntMap raw() {
        return counts;
    }

    @Override
    public Component<EntityStore> clone()
    {
        EffectStacksComponent copy = new EffectStacksComponent();
        copy.counts.putAll(counts);
        copy.decayAt.putAll(decayAt);
        copy.lastKnownTick = lastKnownTick;
        copy.pendingRebase = pendingRebase;
        return copy;
    }

    /**
     * One entry per populated slot, as {@code effectId#slot=count#remainingTicks}. Ids rather than
     * indices, remaining rather than absolute ticks — see the class doc for why both matter.
     */
    @Nonnull
    private String[] encode()
    {
        List<String> entries = new ArrayList<>(counts.size());
        for (Long2IntMap.Entry entry : counts.long2IntEntrySet())
        {
            long packed = entry.getLongKey();
            int effectIndex = effectIndexOf(packed);

            EntityEffect asset = EntityEffect.getAssetMap().getAsset(effectIndex);
            if (asset == null) continue; // Index no longer names an effect — nothing to restore it to.

            long remaining = Math.max(0L, decayAt.get(packed) - lastKnownTick);
            entries.add(asset.getId() + FIELD + slotOf(packed) + '='
                    + entry.getIntValue() + FIELD + remaining);
        }
        return entries.toArray(String[]::new);
    }

    /** Inverse of {@link #encode()}; entries naming an unknown effect or malformed numbers are dropped. */
    private void decode(String[] entries)
    {
        counts.clear();
        decayAt.clear();
        pendingRebase = true;
        if (entries == null) return;

        for (String entry : entries)
        {
            int eq = entry.indexOf('=');
            if (eq <= 0) continue;

            String key = entry.substring(0, eq);
            String value = entry.substring(eq + 1);
            int keySplit = key.indexOf(FIELD);
            int valueSplit = value.indexOf(FIELD);
            if (keySplit <= 0 || valueSplit <= 0) continue;

            int effectIndex = EntityEffect.getAssetMap().getIndex(key.substring(0, keySplit));
            if (effectIndex == Integer.MIN_VALUE || effectIndex < 0) continue;

            try
            {
                int slot = Integer.parseInt(key.substring(keySplit + 1));
                int count = Integer.parseInt(value.substring(0, valueSplit));
                long remaining = Long.parseLong(value.substring(valueSplit + 1));
                if (count <= 0) continue;

                long packed = key(effectIndex, slot);
                counts.put(packed, count);
                if (remaining > 0L) decayAt.put(packed, remaining);
            }
            catch (NumberFormatException ignored) {}
        }
    }

    static
    {
        CODEC = BuilderCodec.builder(EffectStacksComponent.class, EffectStacksComponent::new)
                .append(new KeyedCodec<>("Stacks", Codec.STRING_ARRAY),
                        EffectStacksComponent::decode, EffectStacksComponent::encode).add()
                .build();
    }
}
