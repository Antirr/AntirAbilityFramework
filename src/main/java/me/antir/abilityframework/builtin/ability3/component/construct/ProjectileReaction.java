package me.antir.abilityframework.builtin.ability3.component.construct;

import com.hypixel.hytale.codec.codecs.EnumCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability3.AbilitiesModule;
import me.antir.abilityframework.builtin.ability3.core.program.AbilityProgram;
import me.antir.abilityframework.builtin.ability3.core.program.ActionList;

/**
 * A defender-side interception for incoming projectiles (design doc 8.10). An active ability,
 * construct, or any entity that carries this component changes what happens when a projectile
 * sweeps into it — consulted at the moment of contact, NOT as a proximity field (the projectile
 * flies normally until it actually reaches the bounding box). Granted/removed by abilities
 * ({@code ApplyProjectileReaction}/{@code RemoveProjectileReaction}); its mere presence is the
 * gate for {@link Outcome#Stop} ("until the ability ends" = until this component is removed).
 */
public class ProjectileReaction implements Component<EntityStore>
{
    public enum Outcome
    {
        /** The projectile passes through this entity (no hit registered) and keeps flying. */
        Ignore,
        /** The projectile freezes in place on contact and stays frozen until this component is gone. */
        Stop,
        /** The projectile reflects (velocity reversed); the original caster stays the owner but it can now strike them. */
        Redirect,
        /** Run this entity's reaction actions, then let the projectile resolve its normal hit. */
        React;

        public static final EnumCodec<Outcome> CODEC = new EnumCodec<>(Outcome.class);
    }

    /** Which projectiles this affects; null = all incoming projectiles. */
    public ConstructFilter filter;
    public Outcome outcome = Outcome.Stop;
    /** For React: the program + actions to run on this entity (target = the projectile). */
    public AbilityProgram program;
    public ActionList reactActions = ActionList.EMPTY;

    public static ComponentType<EntityStore, ProjectileReaction> getComponentType() {
        return AbilitiesModule.projectileReactionType();
    }

    @Override
    public Component<EntityStore> clone()
    {
        ProjectileReaction copy = new ProjectileReaction();
        copy.filter = filter;
        copy.outcome = outcome;
        copy.program = program;
        copy.reactActions = reactActions;
        return copy;
    }
}
