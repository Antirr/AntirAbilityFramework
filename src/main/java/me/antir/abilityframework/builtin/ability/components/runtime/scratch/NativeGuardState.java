package me.antir.abilityframework.builtin.ability.components.runtime.scratch;

import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.AbilityModule;

/**
 * Last tick's state of the engine-native block, so its up and down edges can be detected (the engine
 * exposes state, not events). One system's scratch memory, deliberately not a marker. Not persisted.
 */
public final class NativeGuardState implements Component<EntityStore>
{
    public boolean wasGuarding;

    /**
     * The live {@code Guard} was raised by the native block, not the {@code Guard} verb, so the two
     * never strip or overwrite each other's guard.
     */
    public boolean ownsGuard;

    /** World tick the last native parry window was opened on; {@code Long.MIN_VALUE} for never. */
    public long lastParryTick = Long.MIN_VALUE;

    public static ComponentType<EntityStore, NativeGuardState> getComponentType() {
        return AbilityModule.get().getNativeGuardStateComponentType();
    }

    @Override
    public Component<EntityStore> clone()
    {
        NativeGuardState copy = new NativeGuardState();
        copy.wasGuarding = this.wasGuarding;
        copy.ownsGuard = this.ownsGuard;
        copy.lastParryTick = this.lastParryTick;
        return copy;
    }
}
