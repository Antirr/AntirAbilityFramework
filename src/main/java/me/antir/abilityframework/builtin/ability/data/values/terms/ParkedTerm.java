package me.antir.abilityframework.builtin.ability.data.values.terms;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.runtime.cast.AbilityCast;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.values.Stage;
import me.antir.abilityframework.builtin.ability.data.values.Term;

import javax.annotation.Nullable;

/**
 * The live progress of whatever the subject has parked (generic over the parking instruction, so a
 * host mod's own instructions get it too). All members are {@link Stage#TICK}.
 *
 * <table>
 *   <caption>The family</caption>
 *   <tr><th>Written</th><th>Reads</th></tr>
 *   <tr><td>{@code Parked.Fraction}</td><td>0..1 through the current instruction</td></tr>
 *   <tr><td>{@code Parked.Seconds}</td><td>seconds since the CAST began</td></tr>
 *   <tr><td>{@code Parked.Any}</td><td>1 when something is parked, else 0</td></tr>
 *   <tr><td>{@code Parked.Is.Chant}</td><td>1 when what is parked is named {@code Chant}, else 0</td></tr>
 * </table>
 */
public final class ParkedTerm implements Term
{
    private static final byte FRACTION = 0;
    private static final byte SECONDS = 1;
    private static final byte ANY = 2;
    private static final byte IS_TAG = 3;

    /** {@code Parked.Is.<Name>} interns its tag once, at link. */
    public static final Binder BINDER = args ->
    {
        if (args == null || args.isEmpty()) return null;
        if (args.startsWith("Is."))
        {
            String name = args.substring(3);
            return name.isEmpty() ? null : new ParkedTerm(IS_TAG, AbilityCast.Duration.tag(name));
        }
        return switch (args)
        {
            case "Fraction" -> new ParkedTerm(FRACTION, 0);
            case "Seconds" -> new ParkedTerm(SECONDS, 0);
            case "Any" -> new ParkedTerm(ANY, 0);
            default -> null;
        };
    };

    private final byte what;
    private final int tagId;

    private ParkedTerm(byte what, int tagId)
    {
        this.what = what;
        this.tagId = tagId;
    }

    @Override
    public Stage getStage() {
        return Stage.TICK;
    }

    @Override
    public float value(AbilityContext context, @Nullable Ref<EntityStore> entityRef)
    {
        Ref<EntityStore> subject = Term.subject(context, true, entityRef);

        // The caster's own cast is already in hand; only a foreign subject costs a fetch.
        boolean own = subject == context.getCasterRef();
        AbilityCast cast = own ? context.cast() : context.getComponent(subject, AbilityCast.getComponentType());
        if (cast == null) return 0.0f;
        AbilityCast.Duration schedule = cast.duration;

        return switch (this.what)
        {
            case FRACTION -> schedule.fraction;
            case SECONDS -> secondsHeld(context, cast);
            case ANY -> 1.0f;
            case IS_TAG -> schedule.tag == this.tagId ? 1.0f : 0.0f;
            default -> 0.0f;
        };
    }

    private static float secondsHeld(AbilityContext ctx, AbilityCast cast)
    {
        int tps = ctx.tps();
        if (tps <= 0) return 0.0f;
        long ticks = ctx.tick() - cast.startTick;
        return ticks <= 0L ? 0.0f : (float) ticks / (float) tps;
    }
}
