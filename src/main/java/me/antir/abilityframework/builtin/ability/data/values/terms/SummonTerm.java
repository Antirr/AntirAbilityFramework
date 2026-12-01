package me.antir.abilityframework.builtin.ability.data.values.terms;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.markers.Summoner;
import me.antir.abilityframework.builtin.ability.data.summon.SummonTames;
import me.antir.abilityframework.builtin.ability.data.summon.TameRecord;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.values.Stage;
import me.antir.abilityframework.builtin.ability.data.values.Term;

import javax.annotation.Nullable;
import java.util.List;

/**
 * What the caster has out, and how they stand with a kind of summon.
 *
 * <pre>
 * "When": "Summon.Out"                 this ability's group is standing
 * "If":   "Summon.DivineDogs.Count >= 2"
 * "When": "!Summon.Summon_Nue.Tamed"
 * "If":   "Summon.Summon_Nue.Fallen"   how many times it has died
 * </pre>
 *
 * <ul>
 * <li>Reads the persisted summon book, not {@code Held} (session-local refs), so it answers the same
 *     after a relog while the pack still stands.</li>
 * <li>The middle name is a recall group for {@code Out}/{@code Count} and an ability id for
 *     {@code Tamed}/{@code Lost}/{@code Called}/{@code Fallen}; omitted, both default to the running
 *     ability.</li>
 * <li>{@link Stage#TICK}: spawns, recalls and deaths happen inside a cast.</li>
 * </ul>
 */
public final class SummonTerm implements Term
{
    private static final int OUT = 0;
    private static final int COUNT = 1;
    private static final int TAMED = 2;
    /** Gone for good. */
    private static final int LOST = 3;
    /** Times summoned. */
    private static final int CALLED = 4;
    /** Times died. */
    private static final int FALLEN = 5;

    /** Authored tail per question, indexed by the constants above. */
    private static final List<String> QUESTIONS = List.of("Out", "Count", "Tamed", "Lost", "Called", "Fallen");

    public static final Term.Binder BINDER = SummonTerm::bind;

    /** Empty means "the ability running this", resolved at read time. */
    private final String name;
    private final int question;

    private SummonTerm(String name, int question)
    {
        this.name = name;
        this.question = question;
    }

    @Nullable
    private static Term bind(String args)
    {
        if (args == null || args.isEmpty()) return null;

        int dot = args.lastIndexOf('.');
        String tail = dot > 0 ? args.substring(dot + 1) : args;
        String name = dot > 0 ? args.substring(0, dot) : "";

        int question = QUESTIONS.indexOf(tail);
        // Every form ends in a question; an unknown tail is a link error, not a group name.
        return question < 0 ? null : new SummonTerm(name, question);
    }

    @Override
    public Stage getStage() {
        return Stage.TICK;
    }

    @Override
    public float value(AbilityContext context, @Nullable Ref<EntityStore> entityRef)
    {
        // Through the context, not the program: bind conditions run on Program.EMPTY (id ""), and an
        // empty subject means "every group", so one standing summon would block all others.
        String subject = this.name.isEmpty() ? context.abilityId() : this.name;

        if (this.question == OUT || this.question == COUNT)
        {
            // Cheap marker check first: this is read every pass.
            if (!Summoner.isSummoner(context.getStore(), context.getCasterRef())) return 0.0f;

            // Counting prunes dead or unloaded summons, so no death hook is needed.
            int alive = SummonTames.pruneAndCount(context.getStore(), context.getCasterRef(), subject);
            return this.question == COUNT ? alive : (alive > 0 ? 1.0f : 0.0f);
        }

        TameRecord record = SummonTames.find(context.getStore(), context.getCasterRef(), subject);
        if (record == null) return 0.0f;

        return switch (this.question)
        {
            case TAMED -> record.tamed && !record.lost ? 1.0f : 0.0f;
            case LOST -> record.lost ? 1.0f : 0.0f;
            case CALLED -> record.timesSummoned;
            case FALLEN -> record.timesFallen;
            default -> 0.0f;
        };
    }

    @Override
    public String toString() {
        return "summon[" + (this.name.isEmpty() ? "self" : this.name) + "." + QUESTIONS.get(this.question) + "]";
    }
}
