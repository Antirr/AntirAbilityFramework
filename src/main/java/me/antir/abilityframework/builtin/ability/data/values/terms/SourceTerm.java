package me.antir.abilityframework.builtin.ability.data.values.terms;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerSignal;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.values.Stage;
import me.antir.abilityframework.builtin.ability.data.values.Term;

import javax.annotation.Nullable;
import java.util.Locale;

/**
 * {@code Source.<Kind>}: what kind of thing raised the signal a reaction is answering. 0 outside a
 * reaction.
 *
 * <table>
 *   <caption>The kinds</caption>
 *   <tr><th>{@code Entity}</th><td>something living is behind it</td></tr>
 *   <tr><th>{@code Ability}</th><td>a cast built it (a {@code CastProvenance} is attached)</td></tr>
 *   <tr><th>{@code Interaction}</th><td>an entity source with no ability behind it (native swing)</td></tr>
 *   <tr><th>{@code Projectile}</th><td>it travelled; the source is still the shooter</td></tr>
 *   <tr><th>{@code Environment}</th><td>fall, drowning, lava</td></tr>
 *   <tr><th>{@code Command}</th><td>an operator did it</td></tr>
 *   <tr><th>{@code Any}</th><td>always 1</td></tr>
 * </table>
 *
 * <p>Kinds overlap (an ability's arrow is Entity, Ability and Projectile) and are tested
 * independently. {@code Ability} and {@code Interaction} are mutually exclusive.
 */
public final class SourceTerm implements Term
{
    public static final Binder BINDER = SourceTerm::bind;

    private final int mask;

    private SourceTerm(int mask) {
        this.mask = mask;
    }

    @Nullable
    private static Term bind(String args)
    {
        if (args == null || args.isEmpty()) return null;

        int mask = switch (args.toUpperCase(Locale.ROOT))
        {
            case "ENTITY" -> MarkerSignal.SRC_ENTITY;
            case "ABILITY", "CAST" -> MarkerSignal.SRC_ABILITY;
            case "INTERACTION", "NATIVE" -> MarkerSignal.SRC_INTERACTION;
            case "PROJECTILE" -> MarkerSignal.SRC_PROJECTILE;
            case "ENVIRONMENT", "WORLD" -> MarkerSignal.SRC_ENVIRONMENT;
            case "COMMAND" -> MarkerSignal.SRC_COMMAND;
            case "ANY" -> ~0;
            // Unknown kind: a link error, not a guard that never fires.
            default -> 0;
        };
        return mask == 0 ? null : new SourceTerm(mask);
    }

    @Override
    public Stage getStage() {
        return Stage.TICK;
    }

    @Override
    public float value(AbilityContext context, @Nullable Ref<EntityStore> entityRef)
    {
        MarkerSignal.Signal signal = context.signal();
        if (signal == null) return 0.0f;
        return (signal.sourceKind & this.mask) != 0 ? 1.0f : 0.0f;
    }
}
