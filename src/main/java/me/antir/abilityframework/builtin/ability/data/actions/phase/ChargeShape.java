package me.antir.abilityframework.builtin.ability.data.actions.phase;

import me.antir.abilityframework.data.asset.Bson;
import org.bson.BsonDocument;

import java.util.Arrays;

/**
 * Readout metadata for a charge chain: step names in order and the author's {@code Readout} flags.
 * Compile-time only; nothing at runtime reads it. Exists because the flattened segments no longer
 * say which belong together.
 *
 * <pre>
 * { "Charge": { "Steps": { … } }, "Readout": { "Steps": true, "Output": true } }
 * { "Charge": 3.0, "Readout": { "Progress": true } }
 * { "Charge": 0.2, "Readout": { } }                      // draw nothing
 * </pre>
 *
 * Omitting {@code Readout} infers: named steps draw steps and output, unnamed draw nothing.
 */
public final class ChargeShape
{
    public static final ChargeShape NONE = new ChargeShape(new String[0], false, false, false);

    /** One per authored step; an unnamed step holds {@code ""}, never null. */
    private final String[] names;

    private final boolean steps;
    private final boolean output;
    private final boolean progress;

    private ChargeShape(String[] names, boolean steps, boolean output, boolean progress)
    {
        this.names = names;
        this.steps = steps;
        this.output = output;
        this.progress = progress;
    }

    /** Reads {@code Readout} off the charge entry, falling back to what the names imply. */
    public static ChargeShape compile(BsonDocument entry, String[] names)
    {
        boolean named = Arrays.stream(names).anyMatch(name -> name != null && !name.isEmpty());
        BsonDocument declared = Bson.doc(entry, "Readout");
        if (declared == null) return new ChargeShape(names, named, named, false);

        return new ChargeShape(names,
            Bson.bool(declared, "Steps", false),
            Bson.bool(declared, "Output", false),
            Bson.bool(declared, "Progress", false));
    }

    /** Steps declared; 1 for a lone charge. The trailing hang is not a step. */
    public int count() {
        return this.names.length;
    }

    /** {@code ""} when unnamed or out of range. */
    public String name(int index) {
        return index >= 0 && index < this.names.length ? this.names[index] : "";
    }

    public boolean showsSteps() {
        return this.steps;
    }

    /** Draw the build-up's magnitude. */
    public boolean showsOutput() {
        return this.output;
    }

    /** Draw a plain fill-to-full clock for the hold itself. */
    public boolean showsProgress() {
        return this.progress;
    }

    public boolean showsAnything() {
        return this.steps || this.output || this.progress;
    }
}
