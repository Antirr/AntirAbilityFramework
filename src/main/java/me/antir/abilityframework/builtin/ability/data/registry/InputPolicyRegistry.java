package me.antir.abilityframework.builtin.ability.data.registry;

import com.hypixel.hytale.logger.HytaleLogger;
import me.antir.abilityframework.builtin.ability.data.cast.InputPolicy;
import me.antir.abilityframework.builtin.ability.data.cast.Inputs;
import me.antir.abilityframework.builtin.ability.data.program.AbilityCompiler;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.asset.InputPolicyAsset;
import me.antir.abilityframework.builtin.ability.data.values.Predicate;
import org.bson.BsonDocument;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * The published table of input policies, an array indexed by interned {@link Inputs} id (the lookup is
 * on the press path). Installed wholesale on load. Also read at compile time: the ability compiler asks
 * whether a move's button aims so it can declare the keys the policy will seed.
 */
public final class InputPolicyRegistry
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    /** Null entries for buttons with no policy. */
    private static volatile InputPolicy[] byInput = InputPolicy.EMPTY_ARRAY;

    private InputPolicyRegistry() {}

    /** Replaces the whole table. Load time only. */
    public static void install(Collection<InputPolicyAsset> assets)
    {
        List<InputPolicy> compiled = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        int failed = 0;

        for (InputPolicyAsset asset : assets)
        {
            if (asset == null || asset.getId() == null || asset.getId().isEmpty() || asset.isAbstract()) continue;

            errors.clear();
            InputPolicy policy = compile(asset, errors);
            if (!errors.isEmpty())
            {
                failed++;
                for (String error : errors)
                    LOGGER.atWarning().log("input policy '%s': %s", asset.getId(), error);
            }
            if (policy != null) compiled.add(policy);
        }

        int width = 0;
        for (InputPolicy policy : compiled)
            width = Math.max(width, policy.input() + 1);

        InputPolicy[] table = width == 0 ? InputPolicy.EMPTY_ARRAY : new InputPolicy[width];
        for (InputPolicy policy : compiled)
        {
            InputPolicy existing = table[policy.input()];
            // Two files claiming one button: first wins and the clash is reported, not merged
            // (otherwise the winner would depend on pack order).
            if (existing != null)
            {
                LOGGER.atWarning().log("input policy '%s' and '%s' both claim button '%s'; '%s' is ignored",
                    existing.id(), policy.id(), Inputs.name(policy.input()), policy.id());
                continue;
            }
            table[policy.input()] = policy;
        }

        byInput = table;
        LOGGER.atInfo().log("ability: compiled %d input policies (%d had errors)", compiled.size(), failed);
    }

    /**
     * {@link Inputs#NONE} always answers null: a buttonless cast (script, NPC, menu) would otherwise
     * wait on a settle for a release that never comes.
     */
    @Nullable
    public static InputPolicy of(int input)
    {
        if (input == Inputs.NONE || input < 0) return null;

        InputPolicy[] table = byInput;
        return input < table.length ? table[input] : null;
    }

    /** Whether any policy is installed; the table is empty exactly when none compiled. */
    public static boolean any() {
        return byInput.length > 0;
    }

    /**
     * Conditions compile detached (they run before any cast exists). The owner id is prefixed with
     * {@code Input/} because the term table is one flat namespace shared with abilities, so a policy
     * and an ability both named {@code Dodge} would otherwise collide.
     *
     * @return null when it names no button
     */
    @Nullable
    private static InputPolicy compile(InputPolicyAsset asset, List<String> errors)
    {
        String spelling = asset.input();
        if (spelling == null || spelling.isEmpty())
        {
            errors.add("names no Input to govern");
            return null;
        }

        int input = Inputs.intern(spelling);
        AbilityCompiler compiler = AbilityCompiler.forOwner("Input/" + asset.getId(), 1, errors);

        Predicate refuse;
        Predicate still;
        compiler.beginDetached();
        try
        {
            refuse = asset.refuse() == null ? null : compiler.predicate(asset.refuse(), "Refuse");
            still = asset.still() == null ? null : compiler.predicate(asset.still(), "Still");
        }
        finally
        {
            compiler.endDetached();
        }

        BsonDocument settle = asset.settle();
        BsonDocument poll = asset.poll();
        BsonDocument allowance = asset.allowance();

        float settleStill = Bson.f(settle, "Still", 0.0f);
        float settleMoving = Bson.f(settle, "Moving", 0.0f);
        float memory = Bson.f(allowance, "Memory", 0.0f);
        int presses = Bson.i(allowance, "Presses", 0);

        // The counter is re-read at the verdict; a memory that lapsed during the settle would let a
        // held key through as a tap.
        if (presses > 0 && memory > 0.0f && memory <= Math.max(settleStill, settleMoving))
        {
            errors.add("Allowance.Memory (" + memory + "s) must outlast the longest Settle ("
                + Math.max(settleStill, settleMoving) + "s), or a press waiting out the settle re-reads"
                + " a counter that has already lapsed and a held key reads as a tap");
        }

        // Half-written still branches; the runtime would silently ignore them.
        if (asset.still() == null && settleStill > 0.0f)
            errors.add("declares Settle.Still but no Still condition to decide when it applies");
        if (asset.still() != null && settleStill <= 0.0f && settleMoving <= 0.0f)
            errors.add("declares a Still condition but neither Settle window, so it decides nothing");

        return new InputPolicy(asset.getId(), input, refuse, still,
            settleStill, settleMoving,
            Bson.f(poll, "Every", 0.0f), Bson.i(poll, "Rungs", 0),
            presses, memory, asset.aim());
    }
}
