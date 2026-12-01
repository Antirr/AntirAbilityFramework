package me.antir.abilityframework.builtin.ability3.core.triggers;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;
import me.antir.abilityframework.builtin.ability3.core.slots.SlotActivateInteraction;

/**
 * Activates when this ability's LOADOUT BUTTON is tapped {@code Taps} times in quick succession —
 * the input door behind "double-tap the slot key to arm something", the slot-button sibling of
 * {@code OnMovementState}'s {@code Edge: Tap} door. Fired by
 * {@link SlotActivateInteraction}, which owns the
 * sequence window; this type only declares WHICH sequence it wants.
 *
 * <pre>{"Type": "OnSlotTap", "Taps": 2}
 * {"Type": "OnSlotTap", "Source": "Select", "Taps": 2}</pre>
 *
 * <p><b>Source</b> picks what is being counted, and the two differ in more than bookkeeping:
 * <ul>
 * <li>{@code Focus} (default) counts BUTTON TAPS, whatever the selection did in between. It is the
 *     safe default because it lets the interaction suppress the intermediate deselect, so an
 *     {@code OnDeselect} teardown (a held orb, a stance aura) is never torn down and rebuilt by a
 *     player merely arming something.</li>
 * <li>{@code Select} counts taps that actually SELECTED this ability, i.e. selection transitions.
 *     Use it when selection genuinely is the signal; accept that each arm attempt runs a real
 *     deselect → select cycle.</li>
 * </ul>
 *
 * <p>Unlike {@code OnMovementState}, this door resolves with NO waiting: each tap fires its own
 * running count, so a {@code Taps: 2} door opens the instant the second tap lands rather than after
 * a repeat window. Exact-count matching keeps a {@code Taps: 1} and a {@code Taps: 2} door on the
 * same ability from firing off each other, but a THIRD tap will additionally open a {@code Taps: 3}
 * door — the deliberate trade for zero added input latency on the common path.
 */
public class OnSlotTapTrigger extends EventTrigger<OnSlotTapTrigger.Tap>
{
    /** Claimed once, held in a static so the family exists before any program compiles. */
    public static final TriggerFamily<Tap> FAMILY = TriggerFamily.claim("OnSlotTap", Tap.class);

    /** What the sequence counts — see the class doc for why the choice is not cosmetic. */
    public enum Source
    {
        Focus,
        Select;

        public static final EnumCodec<Source> CODEC = new EnumCodec<>(Source.class);
    }

    /** The fired payload: one resolved tap sequence on one loadout slot. */
    public record Tap(Source source, int taps, int loadoutSlot) {}

    public static final BuilderCodec<OnSlotTapTrigger> CODEC =
        BuilderCodec.builder(OnSlotTapTrigger.class, OnSlotTapTrigger::new, Trigger.ABSTRACT_CODEC)
            .append(new KeyedCodec<>("Source", Source.CODEC), (t, v) -> t.source = v != null ? v : Source.Focus, t -> t.source)
            .documentation("What the sequence counts: \"Focus\" (default) counts button taps and lets the "
                    + "intermediate deselect be suppressed; \"Select\" counts taps that actually selected this "
                    + "ability, which means each attempt runs a real deselect/select cycle.").add()
            .<Integer>append(new KeyedCodec<>("Taps", Codec.INTEGER), (t, v) -> t.taps = v != null && v > 0 ? v : 2, t -> t.taps)
            .documentation("Taps in the sequence: 2 double tap, 3 triple. Matched EXACTLY, so a Taps:1 door and a "
                    + "Taps:2 door on the same ability never fire off each other.").add()
            .build();

    private Source source = Source.Focus;
    private int taps = 2;

    public Source source() {
        return source;
    }

    public int taps() {
        return taps;
    }

    @Override
    public TriggerFamily<Tap> family() {
        return FAMILY;
    }

    @Override
    public boolean matches(int level, Tap tap) {
        return tap.source() == source && tap.taps() == taps;
    }

    @Override
    public void link(LinkContext ctx)
    {
        if (taps < 1) ctx.error("OnSlotTap \"Taps\" must be >= 1");
    }
}
