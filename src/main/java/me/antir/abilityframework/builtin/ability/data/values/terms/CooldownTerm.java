package me.antir.abilityframework.builtin.ability.data.values.terms;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.AbilityCooldownsComponent;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.builtin.ability.data.mod.AbilityPrograms;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;
import me.antir.abilityframework.builtin.ability.data.cooldown.CooldownKeys;
import me.antir.abilityframework.builtin.ability.data.values.Stage;
import me.antir.abilityframework.builtin.ability.data.values.Term;

import javax.annotation.Nullable;

/**
 * {@code Cooldown.<What>[.<Row>]}: what a cooldown row currently holds.
 *
 * <pre>
 *   Cooldown.Left                 seconds until spendable; 0 when it is
 *   Cooldown.Charges              charges in hand
 *   Cooldown.Ready                1 when it can be spent
 *   Cooldown.Charges.Guard        a named move of this ability
 *   Cooldown.Left.Fire_Ball/Cast  another ability's move (a bare ability id is its own row)
 * </pre>
 *
 * <ul>
 * <li>No suffix: the cast's move row if it has one, else the ability's.</li>
 * <li>A never-spent row reads as ready and full.</li>
 * <li>{@link Stage#TICK}: cooldowns move while a cast is parked.</li>
 * </ul>
 */
public final class CooldownTerm implements Term
{
    private static final int LEFT = 0;
    private static final int CHARGES = 1;
    private static final int READY = 2;

    public static final Binder BINDER = CooldownTerm::bind;

    private final int reading;

    /** Authored row suffix, or null for the cast's own. Kept as a spelling; resolved per read. */
    @Nullable
    private final String row;

    private CooldownTerm(int reading, @Nullable String row)
    {
        this.reading = reading;
        this.row = row;
    }

    @Nullable
    private static Term bind(String args)
    {
        if (args == null || args.isEmpty()) return null;

        int dot = args.indexOf('.');
        String what = dot < 0 ? args : args.substring(0, dot);
        String row = dot < 0 || dot == args.length() - 1 ? null : args.substring(dot + 1);

        int reading = switch (what)
        {
            case "Left" -> LEFT;
            case "Charges" -> CHARGES;
            case "Ready" -> READY;
            // Null: a link error, rather than a misspelling that reads 0 forever.
            default -> -1;
        };
        return reading < 0 ? null : new CooldownTerm(reading, row);
    }

    @Override
    public Stage getStage() {
        return Stage.TICK;
    }

    @Override
    public float value(AbilityContext context, @Nullable Ref<EntityStore> entityRef)
    {
        AbilityCooldownsComponent cooldowns = context.cooldowns();
        // Nothing ever spent: ready, full, no wait. Checked before composing the key.
        if (cooldowns == null) return this.reading == READY ? 1.0f : 0.0f;

        int key = keyOf(context);
        if (key == CooldownKeys.UNKNOWN) return this.reading == READY ? 1.0f : 0.0f;

        long tick = context.tick();
        int tps = context.tps();
        return switch (this.reading)
        {
            case CHARGES -> cooldowns.charges(key, tick, tps);
            case READY -> cooldowns.ready(key, tick, tps) ? 1.0f : 0.0f;
            default -> cooldowns.remaining(key, tick, tps) / (float) Math.max(1, tps);
        };
    }

    /**
     * Resolved per read: the term is a shared flyweight, so the running ability is unknown at link.
     * The first read of a row interns its key.
     */
    private int keyOf(AbilityContext context)
    {
        if (this.row != null) return CooldownKeys.resolve(this.row);

        Program program = context.program();
        String abilityId = program != null ? program.id() : null;
        if (abilityId == null || abilityId.isEmpty()) return CooldownKeys.UNKNOWN;

        // Same order the cost side composes rows in. Through the caster: on a modded ability the
        // move indexes belong to the variant, and the file's name table would misname the row.
        ProgramRegistry.Compiled compiled = AbilityPrograms.of(context.getStore(), context.getCasterRef(),
            abilityId, context.tick(), context.tps());
        int moveIndex = context.cast().moveIndex;
        if (compiled != null && moveIndex >= 0 && moveIndex < compiled.moveNames().length)
        {
            String moveName = compiled.moveNames()[moveIndex];
            if (moveName != null && !moveName.isEmpty()) return CooldownKeys.move(abilityId, moveName);
        }
        return CooldownKeys.ability(abilityId);
    }
}
