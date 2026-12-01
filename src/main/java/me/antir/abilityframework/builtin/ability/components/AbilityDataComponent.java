package me.antir.abilityframework.builtin.ability.components;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.AbilityModule;
import me.antir.abilityframework.builtin.ability.data.keys.DataKey;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;

import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * Entity-scoped data keys that outlive the cast that wrote them (banked charges, construct values).
 * Sparse: only keys something wrote.
 *
 * <ul>
 * <li>Persisted by name, never by id (ids shift with the plugin set); unresolvable names are dropped.</li>
 * <li>Only keys whose {@link DataKey.Lifetime} is saved go to disk. Unsaved is a separate flag from
 *     cleared-on-death ({@link #clearOnDeath()}).</li>
 * </ul>
 */
public final class AbilityDataComponent implements Component<EntityStore>
{
    private static final int[] NO_IDS = new int[0];
    private static final float[] NO_VALUES = new float[0];
    private static final String[] NO_NAMES = new String[0];

    private int[] keyIds = NO_IDS;
    private float[] values = NO_VALUES;
    private int count;

    // Decode landing zone; drained by resolveDecoded().
    private String[] decodedNames = NO_NAMES;
    private float[] decodedValues = NO_VALUES;

    public static ComponentType<EntityStore, AbilityDataComponent> getComponentType() {
        return AbilityModule.get().getAbilityDataComponentType();
    }

    // ======================== READING ========================
    public float get(DataKey key) {
        return getById(key.id(), key.identity());
    }

    public float getById(int keyId, float fallback)
    {
        int at = indexOf(keyId);
        return at >= 0 ? this.values[at] : fallback;
    }

    public boolean has(int keyId) {
        return indexOf(keyId) >= 0;
    }

    private int indexOf(int keyId)
    {
        for (int i = 0; i < this.count; i++)
        {
            if (this.keyIds[i] == keyId) return i;
        }
        return -1;
    }

    // ======================== WRITING ========================
    public void set(DataKey key, float value) {
        setById(key.id(), key.clamp(value));
    }

    public void setById(int keyId, float value)
    {
        int at = indexOf(keyId);
        if (at >= 0)
        {
            this.values[at] = value;
            return;
        }

        if (this.count == this.keyIds.length)
        {
            int capacity = this.count == 0 ? 4 : this.count * 2;
            this.keyIds = Arrays.copyOf(this.keyIds, capacity);
            this.values = Arrays.copyOf(this.values, capacity);
        }
        this.keyIds[this.count] = keyId;
        this.values[this.count] = value;
        this.count++;
    }

    public void clearById(int keyId)
    {
        int at = indexOf(keyId);
        if (at >= 0) removeAt(at);
    }

    /** Swaps the last entry into the hole. */
    private void removeAt(int index)
    {
        int last = --this.count;
        this.keyIds[index] = this.keyIds[last];
        this.values[index] = this.values[last];
    }

    public boolean isEmpty() {
        return this.count == 0 && this.decodedNames.length == 0;
    }

    public int count() {
        return this.count;
    }

    public int keyIdAt(int index) {
        return this.keyIds[index];
    }

    public float valueAt(int index) {
        return this.values[index];
    }

    // ======================== LIFETIME ========================
    /** Drops keys whose lifetime is one life, in place (never a component removal). True when anything went. */
    public boolean clearOnDeath()
    {
        boolean changed = false;
        // Backwards: removal swaps the last entry into the hole.
        for (int i = this.count - 1; i >= 0; i--)
        {
            DataKey key = AbilityVocabulary.key(this.keyIds[i]);
            // An unregistered key is left alone.
            if (key == null || !key.isClearedOnDeath()) continue;

            removeAt(i);
            changed = true;
        }
        return changed;
    }

    // ======================== PERSISTENCE ========================
    /** Shared by both codec getters so names and values stay paired entry for entry. */
    private boolean isSavedAt(int index)
    {
        DataKey key = AbilityVocabulary.key(this.keyIds[index]);
        return key != null && key.isSaved();
    }

    private int savedCount()
    {
        int kept = 0;
        for (int i = 0; i < this.count; i++)
        {
            if (isSavedAt(i)) kept++;
        }
        return kept;
    }

    public String[] savedNames()
    {
        String[] out = new String[savedCount()];
        int at = 0;
        for (int i = 0; i < this.count; i++)
        {
            if (isSavedAt(i)) out[at++] = AbilityVocabulary.key(this.keyIds[i]).name();
        }
        return out;
    }

    public float[] savedValues()
    {
        float[] out = new float[savedCount()];
        int at = 0;
        for (int i = 0; i < this.count; i++)
        {
            if (isSavedAt(i)) out[at++] = this.values[i];
        }
        return out;
    }

    public void setSavedNames(String[] value) {
        this.decodedNames = value != null ? value : NO_NAMES;
    }

    public void setSavedValues(float[] value) {
        this.decodedValues = value != null ? value : NO_VALUES;
    }

    /** Re-interns decoded names into live ids; names nothing registered this session are dropped. */
    public void resolveDecoded()
    {
        int length = Math.min(this.decodedNames.length, this.decodedValues.length);
        for (int i = 0; i < length; i++)
        {
            DataKey key = AbilityVocabulary.key(this.decodedNames[i]);
            if (key == null) continue;
            setById(key.id(), this.decodedValues[i]);
        }
        this.decodedNames = NO_NAMES;
        this.decodedValues = NO_VALUES;
    }

    public static final BuilderCodec<AbilityDataComponent> CODEC =
        BuilderCodec.builder(AbilityDataComponent.class, AbilityDataComponent::new)
            .append(new KeyedCodec<>("Keys", Codec.STRING_ARRAY),
                AbilityDataComponent::setSavedNames, AbilityDataComponent::savedNames).add()
            .append(new KeyedCodec<>("Values", Codec.FLOAT_ARRAY),
                AbilityDataComponent::setSavedValues, AbilityDataComponent::savedValues).add()
            .afterDecode(AbilityDataComponent::resolveDecoded)
            .build();

    @Override
    public Component<EntityStore> clone()
    {
        AbilityDataComponent copy = new AbilityDataComponent();
        copy.keyIds = Arrays.copyOf(this.keyIds, this.keyIds.length);
        copy.values = Arrays.copyOf(this.values, this.values.length);
        copy.count = this.count;
        return copy;
    }
}
