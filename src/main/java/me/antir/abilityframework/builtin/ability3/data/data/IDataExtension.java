package me.antir.abilityframework.builtin.ability3.data.data;

import me.antir.abilityframework.builtin.ability3.component.AbilityData;

/**
 * Marker for a typed unit of per-entity ability data attached to {@link AbilityData} — the entity
 * analogue of {@code IItemExtension} (items) and {@code IDamageMetadata} (damage events): a plain
 * class that just holds data. The TYPE registers once with a short type key ({@code "Taming"});
 * INSTANCES then attach dynamically under any ability/role id, stored as
 * {@code "<id>=<typeKey>"}:
 *
 * <pre>
 * DataExtensions.register(TameData.class, "Taming", TameData.CODEC, TameData::new); // module setup
 * TameData tame = data.ensureExtension(abilityId, TameData.class);   // attach on first contact
 * TameData tame = data.getExtension(abilityId, TameData.class);      // read, null if absent
 * data.forEachExtension(TameData.class, (id, t) -> ...);             // enumerate all instances
 * </pre>
 *
 * <p>Extensions persist with the AbilityData component (encoded per key by
 * {@link DataExtensionsCodec}), so unlike the scalar axes they can hold FULL structure — and since
 * instances are per-id, a special ability can carry its own bespoke progression by attaching
 * another registered type under its id. Use an extension when a feature outgrows numbers/flags;
 * use the scalar axes when a single value does.
 */
public interface IDataExtension
{
    /** Deep copy for {@link AbilityData#clone} — extension state must never be shared across entities. */
    IDataExtension copy();
}
