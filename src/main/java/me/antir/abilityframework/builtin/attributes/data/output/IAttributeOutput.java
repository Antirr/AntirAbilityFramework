package me.antir.abilityframework.builtin.attributes.data.output;

import com.hypixel.hytale.codec.lookup.CodecMapCodec;

/**
 * Declares what an attribute propagates to other systems when its effective value changes.
 *
 * <p>Called by the attribute system's handlers after computing a new effective value.
 * {@link #apply} installs a derived modifier on the target; {@link #remove} tears it down.
 *
 * <p>Registered implementations: {@code "Attribute"}, {@code "EntityStat"}.
 */
public interface IAttributeOutput
{
    CodecMapCodec<IAttributeOutput> CODEC = new CodecMapCodec<>("Type", false);

    /** Install or update a derived modifier on the target using the new effective value. */
    void apply(AttributeOutputContext ctx);

    /** Remove the derived modifier installed by {@link #apply} when the source is cleared. */
    void remove(AttributeOutputContext ctx);
}
