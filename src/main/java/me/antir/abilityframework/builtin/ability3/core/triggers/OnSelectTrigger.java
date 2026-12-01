package me.antir.abilityframework.builtin.ability3.core.triggers;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import me.antir.abilityframework.builtin.ability3.data.link.LinkContext;

/**
 * Activates when THIS ability becomes the active bar's SELECTION (its loadout slot is
 * highlighted — a slot-button tap, a hold-select, a {@code SelectAbility} action, or a
 * bar switch landing on it). Fired by {@code SlotHeldSystem}'s selection watcher,
 * slot-scoped like OnLevelUp, so only the newly selected ability reacts:
 *
 * <pre>{"Type": "OnSelect"}</pre>
 *
 * On a move, the move casts itself; as a top-level trigger, the ability activates. Lets
 * an ability manifest a persistent companion (a held orb, a stance aura) the moment it is
 * armed, with {@link OnDeselectTrigger} as the teardown edge.
 */
public class OnSelectTrigger extends EventTrigger<Void>
{
    public static final BuilderCodec<OnSelectTrigger> CODEC =
        BuilderCodec.builder(OnSelectTrigger.class, OnSelectTrigger::new, Trigger.ABSTRACT_CODEC).build();

    @Override
    public TriggerFamily<Void> family() {
        return TriggerFamily.ON_SELECT;
    }

    @Override
    public void link(LinkContext ctx) {}
}
