package me.antir.abilityframework.builtin.ability.data.actions.resource;

import me.antir.abilityframework.builtin.ability.components.AbilityCooldownsComponent;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.cooldown.CooldownKeys;
import me.antir.abilityframework.builtin.ability.data.cooldown.CooldownPool;
import me.antir.abilityframework.builtin.ability.data.keys.DataKey;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.builtin.ability.data.registry.ProgramRegistry;
import me.antir.abilityframework.data.Tags;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Pulls cooldowns in, or hands spent charges back.
 *
 * <pre>
 * { "ModifyCooldown": { "Seconds": -0.8 } }
 * { "ModifyCooldown": { "Seconds": "-0.6 - 0.2 * Level", "Charges": "-0.03 - 0.005 * Level" } }
 * { "ModifyCooldown": { "Ability": "Void_Burst", "Seconds": -2 } }
 * { "ModifyCooldown": { "Tag": "arcane.class.domain", "Seconds": -1 } }
 * { "ModifyCooldown": { "Seconds": "-0.6 - 0.4 * Level", "Step": 1 } }
 * { "ModifyCooldown": { "Ability": "Parry_Fatigue", "Refill": true } }
 * </pre>
 *
 * The opposite of {@link TriggerCooldown}. Negative helps the caster on both axes.
 *
 * <ul>
 * <li>{@code Seconds} and {@code Charges} are rates per second of pulse, so the pulse interval only
 *     changes smoothness. Sub-whole remainders are banked, not rounded away.</li>
 * <li>{@code Charges} returns whole charges outright and cancels the lockout they make redundant,
 *     so its effective value depends on the row's timer. For "recover faster" use {@code Seconds}.</li>
 * <li>{@code Refill}: every spent charge back at once (not a rate), applied last. For pools a
 *     success resets; legal on its own.</li>
 * <li>{@code Step}: seconds of grain the {@code Seconds} reduction lands in, for legibility; same
 *     total over time. Pair with a readout of the same grain.</li>
 * <li>Scope keys ({@code Ability}, {@code Tag}, {@code Shared}): see {@link Scope}.</li>
 * </ul>
 */
public final class ModifyCooldown implements IAction
{
    /** Entity-scoped remainder banks, surviving the cast. */
    private static final DataKey SECONDS_CARRY =
        AbilityVocabulary.registerKey("#CooldownShiftCarry", DataKey.Scope.ENTITY, 0.0f);
    private static final DataKey CHARGE_CARRY =
        AbilityVocabulary.registerKey("#CooldownChargeCarry", DataKey.Scope.ENTITY, 0.0f);

    private final Scope scope;
    @Nullable
    private final Value seconds;
    @Nullable
    private final Value charges;
    @Nullable
    private final Value step;
    private final boolean refill;

    public ModifyCooldown(Scope scope, @Nullable Value seconds, @Nullable Value charges,
                          @Nullable Value step, boolean refill)
    {
        this.scope = scope;
        this.seconds = seconds;
        this.charges = charges;
        this.step = step;
        this.refill = refill;
    }

    /** {@code { "ModifyCooldown": { "Seconds": -0.8 } }}. */
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        boolean hasSeconds = Bson.has(config, "Seconds");
        boolean hasCharges = Bson.has(config, "Charges");
        boolean refill = Bson.bool(config, "Refill", false);
        if (!hasSeconds && !hasCharges && !refill)
        {
            out.error("ModifyCooldown", "needs a \"Seconds\" or a \"Charges\" to shift,"
                + " or a \"Refill\" to hand the whole pool back");
            return;
        }

        if (Bson.has(config, "Step") && !hasSeconds)
        {
            out.error("ModifyCooldown", "\"Step\" is the grain the \"Seconds\" reduction lands on"
                + " and says nothing without one");
        }

        out.emit(new ModifyCooldown(Scope.compile(config, out),
            hasSeconds ? out.value(Bson.get(config, "Seconds"), "ModifyCooldown.Seconds", 0.0f) : null,
            hasCharges ? out.value(Bson.get(config, "Charges"), "ModifyCooldown.Charges", 0.0f) : null,
            Bson.has(config, "Step") ? out.value(Bson.get(config, "Step"), "ModifyCooldown.Step", 0.0f) : null,
            refill));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        AbilityCooldownsComponent cooldowns = ctx.cooldowns();
        if (cooldowns == null) return;

        // Banked once before the row walk, not once per row.
        float pulse = ctx.pulseSeconds();
        long deltaTicks = this.seconds != null
            ? carry(ctx, SECONDS_CARRY, this.seconds.get(ctx) * pulse * ctx.tps(), grain(ctx)) : 0L;
        long refund = this.charges != null
            ? -carry(ctx, CHARGE_CARRY, this.charges.get(ctx) * pulse, 1L) : 0L;

        CooldownPool pool = cooldowns.pool();
        long now = ctx.tick();
        int tps = ctx.tps();
        int give = refund > 0L ? (int) Math.min(Integer.MAX_VALUE, refund) : 0;

        for (int row = 0; row < pool.size(); row++)
        {
            if (!this.scope.covers(pool, row)) continue;

            pool.refresh(row, now, tps);
            if (deltaTicks != 0L) pool.adjust(row, deltaTicks, now, tps);
            if (give > 0) pool.refund(row, give, now, tps);
            // Last, using the row's own max; refund clamps at the ceiling.
            if (this.refill) pool.refund(row, pool.max(row), now, tps);
            // Any row in scope counts as work, even a run that only banked under a Step, so a
            // selector option does not flicker idle on rounding.
            ctx.worked = true;
        }
    }

    /** The {@code Step} grain in ticks, floored at 1. Runtime because only a context knows the tps. */
    private long grain(AbilityContext ctx)
    {
        if (this.step == null) return 1L;
        float seconds = this.step.get(ctx);
        if (seconds <= 0.0f) return 1L;
        return Math.max(1L, Math.round((double) seconds * ctx.tps()));
    }

    /**
     * Banks {@code exact} and returns the whole grains now owed. Truncates toward zero on both signs,
     * so a reduction never overshoots.
     */
    private static long carry(AbilityContext ctx, DataKey key, float exact, long grain)
    {
        float banked = ctx.get(key) + exact;
        long whole = grain <= 1L ? (long) banked : (long) (banked / grain) * grain;
        ctx.set(key, banked - whole);
        return whole;
    }

    /** Which cooldown rows a verb addresses. Shared with the {@code OnCooldown} guard so both agree. */
    public static final class Scope
    {
        /** An authored {@code Ability}, or empty for everything but the running ability. */
        private final String only;
        /**
         * An authored {@code Tag} family, or null. Kept as a spelling and resolved per call: the tag
         * may be interned only when a later ability loads.
         */
        @Nullable
        private final String tag;
        /** The running ability, skipped by the default scope. */
        private final String running;
        private final boolean shared;

        public Scope(String only, @Nullable String tag, String running, boolean shared)
        {
            this.only = only;
            this.tag = tag;
            this.running = running;
            this.shared = shared;
        }

        /** Reads {@code Ability}, {@code Tag} and {@code Shared} (include tag lockout rows). */
        public static Scope compile(@Nullable BsonDocument config, AbilityCompile out)
        {
            String only = Bson.str(config, "Ability", "");
            String tag = Bson.str(config, "Tag", "");
            if (only != null && !only.isEmpty() && tag != null && !tag.isEmpty())
            {
                out.error("Tag", "names a family of abilities and \"Ability\" names one of them;"
                    + " writing both says nothing a reader could act on");
            }
            return new Scope(only != null ? only : "", tag != null && !tag.isEmpty() ? tag : null,
                out.abilityId(), Bson.bool(config, "Shared", false));
        }

        /** Naming an ability covers its own row and its move rows ({@code Fire_Ball/Cast}). */
        public boolean covers(CooldownPool pool, int row)
        {
            String name = CooldownKeys.name(pool.keyAt(row));
            if (name == null || name.isEmpty()) return false;

            // Tag lockout rows are opt-in, so "recover faster" cannot shorten a domain burnout.
            if (CooldownKeys.isTagRow(name)) return this.shared;

            // The row's ability (moves have no tags) must carry the tag. The running ability is not
            // excluded from a tag scope.
            if (this.tag != null)
            {
                int index = Tags.indexOf(this.tag);
                if (index == Tags.UNKNOWN) return false;

                ProgramRegistry.Compiled compiled = ProgramRegistry.of(abilityOf(name));
                return compiled != null && compiled.hasTag(index);
            }

            if (!this.only.isEmpty()) return belongsTo(name, this.only);
            // The running ability is on cooldown while it channels; counting it would make the
            // guard trivially true.
            return !belongsTo(name, this.running);
        }

        /** {@code Fire_Ball} out of {@code Fire_Ball/Cast}. */
        private static String abilityOf(String rowName)
        {
            int slash = rowName.indexOf('/');
            return slash < 0 ? rowName : rowName.substring(0, slash);
        }

        private static boolean belongsTo(String rowName, String abilityId)
        {
            return rowName.equals(abilityId)
                || (rowName.length() > abilityId.length()
                    && rowName.charAt(abilityId.length()) == '/'
                    && rowName.startsWith(abilityId));
        }
    }
}
