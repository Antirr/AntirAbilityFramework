package me.antir.abilityframework.builtin.ability3.core.triggers;

import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.protocol.InteractionType;

/**
 * The INPUT door (moves-runners-dispatch design 6.2), the built-in {@link Trigger.Binding}:
 * a move activates when its bound input slot is pressed while all its variant bits are
 * set. Declared ON a move ({@code MoveDef "Triggers"}), it is the typed replacement for
 * the move's legacy flat {@code "Slot"}/{@code "Variants"} keys — same dispatch, just
 * first-class alongside the {@link EventTrigger}s so a move decides how it is activated
 * in one place.
 *
 * <p>As a Binding it contributes NO {@link #typeBit()} (the press path is a direct bind
 * lookup, not an event-system scan) and never survives compile: the compiler folds it
 * into the move's {@code bindIndex} + {@code variantMask} and discards it.
 *
 * <p>The slot is authored as the engine {@link InteractionType} enum, so decode IS the
 * interning (the {@code EnumCodec} yields the singleton; its {@code getValue()} is the
 * slot ordinal). The variant gate is the shared base {@code "Variants"} key.
 *
 * <pre>{@code { "Type": "Interaction", "Slot": "Primary", "Variants": ["Sneaking"] }}</pre>
 */
public final class InteractionTrigger extends Trigger implements Trigger.Binding
{
    public static final BuilderCodec<InteractionTrigger> CODEC = BuilderCodec.builder(InteractionTrigger.class, InteractionTrigger::new, Trigger.ABSTRACT_CODEC)
        .append(new KeyedCodec<>("Slot", new EnumCodec<>(InteractionType.class)), (t, v) -> t.slot = v != null ? v : InteractionType.Primary, t -> t.slot)
        .documentation("Input slot this move binds to, as an engine InteractionType (Primary, Secondary, Ability1..3, Use, ...).")
        .add()
        .build();

    private InteractionType slot = InteractionType.Primary;

    public InteractionTrigger()
    {
    }

    /** Code-authoring: bind to a slot with optional state variants. */
    public InteractionTrigger(InteractionType slot, String... variants)
    {
        this.slot = slot != null ? slot : InteractionType.Primary;
        variants(variants);
    }

    @Override
    public boolean moveOnly() {
        return true;
    }

    @Override
    public String slotName() {
        return slot.name();
    }

    public InteractionType slot() {
        return slot;
    }
}
