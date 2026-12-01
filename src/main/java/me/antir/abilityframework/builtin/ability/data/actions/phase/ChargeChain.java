package me.antir.abilityframework.builtin.ability.data.actions.phase;

import me.antir.abilityframework.builtin.ability.data.movement.MovementProfile;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Flattens an authored charge's {@code Steps} into consecutive {@link Charge} segments with the
 * crossing actions inline between them; hand-authoring those instructions gives the same program.
 *
 * <pre>
 * Steps: { "Weak": 0.8, "Max": { Time: 1.2, Do: [...] } }, Hang: true
 *
 *   Charge{ 0.8, resets }      tag=Weak
 *   ...Weak's actions...
 *   Charge{ 1.2 }              tag=Max
 *   ...Max's actions...
 *   Charge{ no clock }         tag=Max      &lt;- the hang
 * </pre>
 *
 * <ul>
 * <li>A step's actions follow its segment (crossing means having held for its time).</li>
 * <li>Every segment exits past the whole chain, so an early release skips unreached actions.</li>
 * <li>Every segment also points at the next, so a tier the standing charge covers is stepped over.</li>
 * </ul>
 */
public final class ChargeChain
{
    /**
     * One authored step. The crossing actions are an emitter, not a compiled list, so they are
     * emitted inline and may park.
     *
     * @param time     null or non-positive means no clock
     * @param name     becomes the parked cast's tag; may be empty
     * @param crossing null for a step with no body
     */
    public record Step(@Nullable Value time, String name, @Nullable Runnable crossing)
    {
        public static Step of(@Nullable Value time, String name) {
            return new Step(time, name, null);
        }

        /** {@code "Weak": 0.6} or {@code "Weak": { "Time": 0.6, "Do": [ … ] }}. */
        public static Step compile(String name, BsonValue authored, AbilityCompile out)
        {
            if (Bson.isScalar(authored)) return of(out.value(authored, "Time", 0.0f), name);

            BsonDocument config = Bson.asDoc(authored);
            Value time = Bson.has(config, "Time") ? out.value(Bson.get(config, "Time"), "Time", 0.0f) : null;

            BsonValue crossing = Bson.get(config, "Do");
            return new Step(time, name,
                crossing == null || crossing.isNull() ? null : () -> out.inline(crossing));
        }
    }

    private ChargeChain() {}

    /**
     * Emits the chain. Chain-wide policies (shape, movement, decay, into, spend) are stamped on every
     * segment.
     *
     * @param fireOnRelease governs the first segment only; later segments always continue
     * @param hang          append a clockless segment so the top tier holds until release
     * @param stepped       segments are tiers; false makes the chain a windup that counts nothing
     */
    public static void emit(AbilityCompile out, List<Step> steps, boolean fireOnRelease,
                            boolean hang, boolean interruptable, boolean stepped,
                            @Nullable Boolean spend, ChargeShape shape,
                            @Nullable MovementProfile movement, @Nullable Value decay, int into)
    {
        if (steps.isEmpty()) return;

        List<Charge> segments = new ArrayList<>(steps.size() + 1);
        // Each segment's pc, so a covered segment can skip to the next one.
        List<Integer> counters = new ArrayList<>(steps.size() + 1);
        boolean lastHasClock = false;

        for (int i = 0; i < steps.size(); i++)
        {
            Step step = steps.get(i);
            // Only the first segment can refuse on release.
            Charge segment = new Charge(step.time(), i > 0 || fireOnRelease, i == 0, interruptable);
            int pc = out.emit(segment);
            out.tag(pc, step.name());
            segments.add(segment);
            counters.add(pc);
            lastHasClock = step.time() != null;

            if (step.crossing() != null) step.crossing().run();
        }

        // Skipped when the chain already ends clockless.
        if (hang && lastHasClock)
        {
            Step last = steps.get(steps.size() - 1);
            Charge held = new Charge(null, true, false, interruptable);
            int pc = out.emit(held);
            out.tag(pc, last.name());
            segments.add(held);
            counters.add(pc);
        }

        int exit = out.next();
        int tiers = steps.size();
        for (int i = 0; i < segments.size(); i++)
        {
            Charge segment = segments.get(i);
            segment.setExit(exit);
            segment.setShape(shape);
            segment.setMovement(movement);
            segment.setDecay(decay);
            segment.setInto(into);
            segment.setTiered(stepped);
            segment.setSpend(spend);
            // Tiers run 1..steps. The trailing hang and every segment of an unstepped chain are tier 0
            // and never skip, so a standing chant cannot resolve a windup instantly.
            segment.setStep(i + 1 < counters.size() ? counters.get(i + 1) : exit,
                stepped && i < tiers ? i + 1 : 0);
        }
        segments.get(segments.size() - 1).setLast(true);
    }
}
