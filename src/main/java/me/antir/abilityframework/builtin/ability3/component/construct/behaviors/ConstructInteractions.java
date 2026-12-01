package me.antir.abilityframework.builtin.ability3.component.construct.behaviors;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;

/**
 * Lets the world poke the construct (design doc 8.5): OnHitBy runs when the construct
 * takes damage (attacker seeded), gated by the INTERACTIONS suspension channel.
 * Session-scoped; the lists run against the program captured at spawn.
 */
public class ConstructInteractions implements Component<EntityStore>
{
    private AbilityProgram program;
    private ActionList onHitBy = ActionList.EMPTY;

    public static ComponentType<EntityStore, ConstructInteractions> getComponentType() {
        return AbilitiesModule.constructInteractionsType();
    }

    public static ConstructInteractions of(AbilityProgram program, ActionList onHitBy)
    {
        ConstructInteractions interactions = new ConstructInteractions();
        interactions.program = program;
        interactions.onHitBy = onHitBy;
        return interactions;
    }

    public AbilityProgram program() {
        return program;
    }

    public ActionList onHitBy() {
        return onHitBy;
    }

    @Override
    public Component<EntityStore> clone() {
        return of(program, onHitBy);
    }
}
