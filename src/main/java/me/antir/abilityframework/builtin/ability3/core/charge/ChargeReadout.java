package me.antir.abilityframework.builtin.ability3.core.charge;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;

/**
 * What a hold asks a charge readout to show — the author's declaration, carried to whoever draws it
 * (see {@link ChargeObserver}); the framework itself draws nothing.
 *
 * <p>It exists because "this move is chargeable" and "this hold is worth putting on screen" are not
 * the same claim. A move can use the charge machinery as a plain HOLD DETECTOR — Pull Orb's reel
 * charges only so that a 0.2s threshold can tell a tap from a hold — and a readout appearing for that
 * is pure noise: there is no chant to walk and no cast being powered up.
 *
 * <p><b>Three independent parts, not a menu of combinations.</b> A chant with no magnitude behind it
 * (Steps), a magnitude with no chant (Output — Dismantle's Barrage), and a plain fill-to-full clock
 * (Progress — a domain field's unfurling) are orthogonal, so they are three flags rather than an
 * enum whose values would have to enumerate every pairing.
 *
 * <pre>"Readout": { "Steps": true, "Output": true }
 * "Readout": { "Progress": true }
 * "Readout": {}                                  // draw nothing</pre>
 *
 * <p><b>Omitting the block infers rather than defaulting to nothing.</b> A Chargeable that authors
 * {@code StepNames} has already said its steps are worth naming, so it infers Steps + Output; one
 * that names nothing infers a readout that draws nothing at all.
 */
public final class ChargeReadout
{
    /** The inferred readout for a charge that names its steps. */
    public static final ChargeReadout NAMED = new ChargeReadout(true, true, false);
    /** The inferred readout for a charge that names nothing — a bare hold detector. */
    public static final ChargeReadout NONE = new ChargeReadout(false, false, false);

    public static final BuilderCodec<ChargeReadout> CODEC = BuilderCodec.builder(ChargeReadout.class, ChargeReadout::new)
        .append(new KeyedCodec<>("Steps", Codec.BOOLEAN), (r, v) -> r.steps = v != null && v, r -> r.steps)
        .documentation("Show the named charge steps as a list.").add()
        .append(new KeyedCodec<>("Output", Codec.BOOLEAN), (r, v) -> r.output = v != null && v, r -> r.output)
        .documentation("Show the cast's MAGNITUDE — how strong a release right now would be.").add()
        .append(new KeyedCodec<>("Progress", Codec.BOOLEAN), (r, v) -> r.progress = v != null && v, r -> r.progress)
        .documentation("Show a plain fill-to-full clock for the hold itself (held / MaxSeconds) — for a charge "
                + "whose point is reaching the end rather than the power it reaches, like a domain unfurling. "
                + "Independent of Output; a move may show either, both or neither.").add()
        .build();

    private boolean steps;
    private boolean output;
    private boolean progress;

    public ChargeReadout() {}

    private ChargeReadout(boolean steps, boolean output, boolean progress)
    {
        this.steps = steps;
        this.output = output;
        this.progress = progress;
    }

    public boolean showsSteps() {
        return steps;
    }

    public boolean showsOutput() {
        return output;
    }

    public boolean showsProgress() {
        return progress;
    }

    /** False when this hold wants nothing drawn — the charge feed skips it entirely. */
    public boolean showsAnything() {
        return steps || output || progress;
    }
}
