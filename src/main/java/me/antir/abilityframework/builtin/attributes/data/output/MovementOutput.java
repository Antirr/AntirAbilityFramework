package me.antir.abilityframework.builtin.attributes.data.output;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import me.antir.abilityframework.util.MovementSpeedUtil;

import javax.annotation.Nonnull;

/**
 * Propagates an attribute into how the entity MOVES — a Speed attribute that actually makes you
 * faster, without the attribute system knowing anything about {@code MovementSettings}.
 *
 * <pre>
 * // Server/Entity/Attributes/MovementSpeed.json
 * "Effects": [
 *   { "Type": "Movement", "Field": "Ground", "Mode": "Percent", "Scale": 0.01 },
 *   { "Type": "Movement", "Field": "Jump",   "Mode": "Percent", "Scale": 0.005 }
 * ]
 * </pre>
 *
 * <p>With those, an attribute reading 30 makes ground movement +30% and jump +15%. {@code Scale} is
 * what turns the attribute's own units into the mode's — a percent mode wants a fraction, so an
 * attribute counting whole percent points needs {@code 0.01}.
 *
 * <h2>Why this can exist at all</h2>
 * It is the second publisher into {@code MovementOverrides}, and it did not have to be written
 * against the first. An ability bending speed while it charges and an attribute raising it are two
 * modules that have never heard of each other, both standing under their own name, and the table
 * composes them and re-derives the whole answer whenever either moves. Before there was a table,
 * this class could not have been written twice — whichever of the two wrote the struct last would
 * have erased the other.
 *
 * <p>{@code Percent} is the default and the right mode here: attribute bonuses are the textbook case
 * of contributions that should ADD UP with each other rather than compound. See
 * {@link me.antir.abilityframework.components.MovementOverrides#PERCENT}.
 *
 * <h2>The key is the row's name</h2>
 * {@link AttributeOutputContext#outputKey()} — {@code attr:<id>:out:<n>} — is what this publishes
 * under, exactly as the stat and attribute outputs use it as their modifier key. Two outputs on one
 * attribute therefore get two rows, changing the attribute REPLACES the row rather than adding a
 * second, and {@link #remove} withdraws precisely this one contribution and leaves every other
 * publisher's alone.
 */
public class MovementOutput implements IAttributeOutput
{
    /** How this output's contribution composes with everything else bending the same field. */
    public enum Mode
    {
        /** A fraction that sums with other percents. The default, and what a bonus wants. */
        PERCENT,
        /** A factor that compounds. For a restriction that must hold regardless. */
        MULTIPLY,
        /** Flat units of the field itself. */
        ADD,
        /** An outright override. */
        SET
    }

    public static final BuilderCodec<MovementOutput> CODEC = BuilderCodec
            .builder(MovementOutput.class, MovementOutput::new)
            .append(new KeyedCodec<>("Field", Codec.STRING),
                    (o, v) -> o.field = v != null ? v : "", o -> o.field).add()
            .append(new KeyedCodec<>("Scale", Codec.DOUBLE),
                    (o, v) -> o.scale = v != null ? v : 1.0, o -> o.scale).add()
            .append(new KeyedCodec<>("Mode", new EnumCodec<>(Mode.class, EnumCodec.EnumStyle.CAMEL_CASE)),
                    (o, v) -> o.mode = v != null ? v : Mode.PERCENT, o -> o.mode).add()
            .build();

    /** A field or group name — {@code Ground}, {@code Speed}, {@code Fly}, {@code horizontalFlySpeed}. */
    private String field = "";
    private double scale = 1.0;
    private Mode mode = Mode.PERCENT;

    @Override
    public void apply(@Nonnull AttributeOutputContext ctx)
    {
        if (this.field.isEmpty()) return;

        float amount = (float) (ctx.newValue * this.scale);
        MovementSpeedUtil.Bend bend = MovementSpeedUtil.bend(ctx.outputKey());

        switch (this.mode)
        {
            case MULTIPLY -> bend.multiply(this.field, amount);
            case ADD -> bend.add(this.field, amount);
            case SET -> bend.set(this.field, amount);
            default -> bend.percent(this.field, amount);
        }

        bend.publish(ctx.store, ctx.ref);
    }

    @Override
    public void remove(@Nonnull AttributeOutputContext ctx)
    {
        MovementSpeedUtil.clear(ctx.store, ctx.ref, ctx.outputKey());
    }
}
