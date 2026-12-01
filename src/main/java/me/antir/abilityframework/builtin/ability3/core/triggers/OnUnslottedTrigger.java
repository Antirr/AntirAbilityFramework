package me.antir.abilityframework.builtin.ability3.core.triggers;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Activates when THIS ability LEAVES the loadout — the slot was cleared, overwritten, or the
 * ability was moved out of every bar. The teardown edge for anything an ability keeps running
 * off a {@code Slotted}-scoped door:
 *
 * <pre>{"Type": "OnUnslotted"}</pre>
 *
 * <p>The problem it exists to solve is that {@code Slotted} scope FAILS OPEN on exit. A stance
 * whose upkeep is Slotted-scoped stops being billed the moment the ability leaves the bar, but
 * whatever it applied is still on the caster — so unslotting is a way to keep the effect and stop
 * paying for it. There is no tick to notice this on, because the ticks are exactly what stopped;
 * it has to be an edge.
 *
 * <p>Distinct from {@link OnDeselectTrigger}, which is about the active bar's HIGHLIGHT: a
 * deselected ability is still slotted, still upkept, and merely not the one the move-bar buttons
 * are driving. This door is the harder edge — the ability is gone from the loadout entirely.
 *
 * <p>Forced to {@code Learned} scope ({@link #forcesLearnedScope}): by the time it fires the
 * ability is by definition not slotted, so the default Slotted gate would reject every single
 * firing and the door would look silently broken.
 */
public class OnUnslottedTrigger extends EventTrigger<Void>
{
    public static final BuilderCodec<OnUnslottedTrigger> CODEC =
        BuilderCodec.builder(OnUnslottedTrigger.class, OnUnslottedTrigger::new, Trigger.ABSTRACT_CODEC).build();

    @Override
    public TriggerFamily<Void> family() {
        return TriggerFamily.ON_UNSLOTTED;
    }

    @Override
    protected boolean forcesLearnedScope() {
        return true;
    }

    @Override
    public void link(LinkContext ctx) {}
}
