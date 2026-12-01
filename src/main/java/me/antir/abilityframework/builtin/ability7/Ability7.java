package me.antir.abilityframework.builtin.ability7;

import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.ResourceType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.compile.Definitions;
import me.antir.abilityframework.builtin.ability7.component.AbilityProgress;
import me.antir.abilityframework.builtin.ability7.component.AbilitySet;
import me.antir.abilityframework.builtin.ability7.component.CastState;
import me.antir.abilityframework.builtin.ability7.component.Owned;
import me.antir.abilityframework.builtin.ability7.component.OwnedParts;
import me.antir.abilityframework.builtin.ability7.component.OwnedRoster;
import me.antir.abilityframework.builtin.ability7.component.StatusSet;
import me.antir.abilityframework.builtin.ability7.core.Ability7Config;
import me.antir.abilityframework.builtin.ability7.ext.AbilityExtensions;
import me.antir.abilityframework.builtin.ability7.runtime.A7World;

import java.util.function.Supplier;

/**
 * Static handles to everything the fused framework registers. Filled once by {@link Ability7Module}
 * during setup; read everywhere else.
 */
public final class Ability7
{
    static ComponentType<EntityStore, AbilitySet> abilitySet;
    static ComponentType<EntityStore, CastState> castState;
    static ComponentType<EntityStore, Owned> owned;
    static ComponentType<EntityStore, OwnedRoster> roster;
    static ComponentType<EntityStore, OwnedParts.Timers> timers;
    static ComponentType<EntityStore, OwnedParts.Motion> motion;
    static ComponentType<EntityStore, OwnedParts.Area> area;
    static ComponentType<EntityStore, OwnedParts.Pool> pool;
    static ComponentType<EntityStore, me.antir.abilityframework.builtin.ability7.component.Seals> seals;
    static ComponentType<EntityStore, StatusSet> status;
    static ComponentType<EntityStore, AbilityProgress> progress;
    static ResourceType<EntityStore, A7World> world;
    static Supplier<Ability7Config> config = Ability7Config::new;

    private static final AbilityExtensions EXTENSIONS = new AbilityExtensions();
    private static final Definitions DEFINITIONS = new Definitions();

    private Ability7() {}

    public static ComponentType<EntityStore, AbilitySet> abilitySetType() {
        return abilitySet;
    }

    public static ComponentType<EntityStore, CastState> castStateType() {
        return castState;
    }

    public static ComponentType<EntityStore, Owned> ownedType() {
        return owned;
    }

    /** Whether {@code ref} is an ability7 owned entity (false while ability7 is not loaded): fields and pulls leave them alone. */
    public static boolean isOwned(com.hypixel.hytale.component.ComponentAccessor<EntityStore> access, com.hypixel.hytale.component.Ref<EntityStore> ref) {
        return owned != null && access.getComponent(ref, owned) != null;
    }

    public static ComponentType<EntityStore, OwnedRoster> rosterType() {
        return roster;
    }

    public static ComponentType<EntityStore, OwnedParts.Timers> timersType() {
        return timers;
    }

    public static ComponentType<EntityStore, OwnedParts.Motion> motionType() {
        return motion;
    }

    public static ComponentType<EntityStore, OwnedParts.Area> areaType() {
        return area;
    }

    public static ComponentType<EntityStore, me.antir.abilityframework.builtin.ability7.component.Seals> sealsType() {
        return seals;
    }

    public static ComponentType<EntityStore, OwnedParts.Pool> poolType() {
        return pool;
    }

    public static ComponentType<EntityStore, StatusSet> statusType() {
        return status;
    }

    /** What a player has lived through (witnessed abilities, the near-death watch). On every player. */
    public static ComponentType<EntityStore, AbilityProgress> progressType() {
        return progress;
    }

    public static ResourceType<EntityStore, A7World> worldType() {
        return world;
    }

    public static Ability7Config config() {
        return config.get();
    }

    /** The one extension registry (D13). */
    public static AbilityExtensions extensions() {
        return EXTENSIONS;
    }

    /** Compiled definitions, by asset index. */
    public static Definitions definitions() {
        return DEFINITIONS;
    }
}
