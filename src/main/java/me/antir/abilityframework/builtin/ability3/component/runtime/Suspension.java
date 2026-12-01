package me.antir.abilityframework.builtin.ability3.component.runtime;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;

/**
 * Channel-masked pause/halt (design doc 8.4). Present only while something is
 * suspended — absence is the fast path (archetype membership answers "is anything
 * frozen?"); systems on the slow path test one int. Removed when the mask empties.
 */
public class Suspension implements Component<EntityStore>
{
    public static final int MOTION = 1;
    public static final int ACTIONS = 1 << 1;
    public static final int TIMELINE = 1 << 2;
    public static final int RESERVOIR = 1 << 3;
    public static final int BEHAVIORS = 1 << 4;
    public static final int INTERACTIONS = 1 << 5;
    public static final int ALL = MOTION | ACTIONS | TIMELINE | RESERVOIR | BEHAVIORS | INTERACTIONS;
    public static final int CHANNEL_COUNT = 6;

    public static final BuilderCodec<Suspension> CODEC;

    private int channelMask;
    /** Remaining DespawnComponent lifetime banked while TIMELINE is suspended. */
    private float pausedLifetimeSeconds = -1.0f;

    public static ComponentType<EntityStore, Suspension> getComponentType() {
        return AbilitiesModule.suspensionType();
    }

    /** One mask test; works with a null component (= nothing suspended). */
    public static boolean suspends(Suspension suspension, int channelBit) {
        return suspension != null && (suspension.channelMask & channelBit) != 0;
    }

    /** Convenience lookup + test for systems without the component at hand. */
    public static boolean isSuspended(ComponentAccessor<EntityStore> accessor, Ref<EntityStore> ref, int channelBit) {
        return suspends(accessor.getComponent(ref, getComponentType()), channelBit);
    }

    /** Parses a JSON channel name ("Motion", "All", ...) to its bit; 0 if unknown. Verbatim (case-sensitive). */
    public static int channelBit(String name)
    {
        return switch (name) {
            case "Motion" -> MOTION;
            case "Actions" -> ACTIONS;
            case "Timeline" -> TIMELINE;
            case "Reservoir" -> RESERVOIR;
            case "Behaviors" -> BEHAVIORS;
            case "Interactions" -> INTERACTIONS;
            case "All" -> ALL;
            default -> 0;
        };
    }

    public int mask() {
        return channelMask;
    }

    public void setMask(int mask)
    {
        channelMask = mask & ALL;
    }

    public float pausedLifetimeSeconds() {
        return pausedLifetimeSeconds;
    }

    public void setPausedLifetimeSeconds(float seconds)
    {
        pausedLifetimeSeconds = seconds;
    }

    @Override
    public Component<EntityStore> clone()
    {
        Suspension copy = new Suspension();
        copy.channelMask = channelMask;
        copy.pausedLifetimeSeconds = pausedLifetimeSeconds;
        return copy;
    }

    static
    {
        CODEC = BuilderCodec.builder(Suspension.class, Suspension::new)
                .append(new KeyedCodec<>("Mask", Codec.INTEGER), (s, v) -> s.channelMask = v, s -> s.channelMask).add()
                .append(new KeyedCodec<>("PausedLifetime", Codec.FLOAT), (s, v) -> s.pausedLifetimeSeconds = v, s -> s.pausedLifetimeSeconds)
                .documentation("Remaining despawn seconds captured while TIMELINE is suspended; <0 = none.").add()
                .build();
    }
}
