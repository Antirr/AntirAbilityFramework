package me.antir.abilityframework.builtin.ability3.core.triggers;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Activates when THIS ability STOPS being the active bar's selection — the highlight
 * moved to another slot, was cleared, or the active bar switched away (held-item change).
 * The teardown edge of {@link OnSelectTrigger}, fired by the same slot-scoped watcher so
 * only the ability that lost the selection reacts:
 *
 * <pre>{"Type": "OnDeselect"}</pre>
 *
 * Use it to dismiss whatever OnSelect manifested (despawn the held orb, drop the aura).
 */
public class OnDeselectTrigger extends EventTrigger<Void>
{
    public static final BuilderCodec<OnDeselectTrigger> CODEC =
        BuilderCodec.builder(OnDeselectTrigger.class, OnDeselectTrigger::new, Trigger.ABSTRACT_CODEC).build();

    @Override
    public TriggerFamily<Void> family() {
        return TriggerFamily.ON_DESELECT;
    }

    @Override
    public void link(LinkContext ctx) {}
}
