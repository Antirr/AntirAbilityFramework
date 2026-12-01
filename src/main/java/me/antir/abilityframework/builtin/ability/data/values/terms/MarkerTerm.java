package me.antir.abilityframework.builtin.ability.data.values.terms;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerDefs;
import me.antir.abilityframework.builtin.ability.data.marker.Marks;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.values.Stage;
import me.antir.abilityframework.builtin.ability.data.values.Term;

import javax.annotation.Nullable;

/**
 * {@code Marker.[Target.]<Id>}: the uses left on a mark worn by the caster (or the victim in scope);
 * a mark without a budget reads 1, so the bare form is a presence test.
 *
 * <pre>
 * { "Require": "!Marker.Exhausted" }
 * { "Require": "Marker.Stacks &gt;= 3" }
 * { "DealDamage": { "Amount": "40 * Marker.Target.Exposed" } }
 * </pre>
 *
 * <ul>
 * <li>Unprefixed always means the caster, even inside a reaction or loop.</li>
 * <li>The id is interned at link and minted if no marker file declares it, so a guard can name a
 *     mark another pack places.</li>
 * <li>Never baked: the caster's marks change within a cast.</li>
 * </ul>
 */
public final class MarkerTerm implements Term
{
    private static final String TARGET_PREFIX = "Target.";

    public static final Binder BINDER = MarkerTerm::bind;

    private final int markerId;
    private final boolean readTarget;
    private final Stage stage;

    private MarkerTerm(int markerId, boolean readTarget)
    {
        this.markerId = markerId;
        this.readTarget = readTarget;
        this.stage = readTarget ? Stage.TARGET : Stage.TICK;
    }

    @Nullable
    private static Term bind(String args)
    {
        if (args == null || args.isEmpty()) return null;

        boolean readTarget = args.startsWith(TARGET_PREFIX);
        String name = readTarget ? args.substring(TARGET_PREFIX.length()) : args;
        if (name.isEmpty()) return null;

        return new MarkerTerm(MarkerDefs.id(name), readTarget);
    }

    @Override
    public Stage getStage() {
        return this.stage;
    }

    @Override
    public float value(AbilityContext context, @Nullable Ref<EntityStore> entityRef)
    {
        Ref<EntityStore> subject = Term.subject(context, this.readTarget, entityRef);
        return Marks.strength(context.getStore(), subject, this.markerId, context.tick());
    }
}
