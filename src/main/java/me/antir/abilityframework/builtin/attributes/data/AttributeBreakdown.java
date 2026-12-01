package me.antir.abilityframework.builtin.attributes.data;

import me.antir.abilityframework.builtin.attributes.data.AttributeModifier.ModifierOp;
import me.antir.abilityframework.builtin.attributes.data.AttributeModifier.ModifierTarget;
import me.antir.abilityframework.builtin.attributes.data.clamp.IAttributeBound;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Who put what into an attribute's value — the same arithmetic {@code EntityAttributeValue.evaluateValue}
 * performs, run again with the answer itemised instead of summed.
 *
 * <p>Two callers want the same thing for different reasons. A tooltip wants to say "your melee damage
 * is 24.6: 12.4 body, 2.1 handling, 10.1 reinforcement". The damage layer wants to say "10.1 of that
 * hit was cursed energy". Both are the same question, so there is one answer.
 *
 * <h2>The contributions sum to the value, exactly</h2>
 * That is the property everything here is built around, because a breakdown whose parts do not add up
 * is useless for splitting a damage number and merely embarrassing in a tooltip. Getting it needs one
 * decision the formula does not make on its own.
 *
 * <p>{@code evaluateValue} pre-aggregates: every ADDITIVE lands in one sum, every MULTIPLICATIVE in one
 * product, and the phase is {@code (base + Σa) × Π(1 + m)}. The additive half itemises for free. The
 * multiplicative half does not, because the product is worth more than the sum of its factors and no
 * single factor owns the difference.
 *
 * <p>The amplification {@code L × (Π(1+m) − 1)} is therefore shared out among the multiplicative
 * modifiers <b>in proportion to their own amounts</b>. Proportional rather than sequential is a
 * deliberate choice: modifiers live in a hash map with no stable iteration order, so a sequential
 * walk would credit the same two modifiers differently from one server start to the next. Proportional
 * allocation is order-free, deterministic, and still sums exactly.
 *
 * <h2>Namespaces</h2>
 * A modifier key may carry a namespace before a colon ({@code "CursedEnergy:reinforce_flat"}). This
 * class does not interpret it, it only exposes it: what a namespace MEANS belongs to whoever chose the
 * convention. The damage layer reads it as a {@code DamageCause} and ignores namespaces that do not
 * name one, which is what keeps {@code attr:Toughness:out:0} from being mistaken for a damage type.
 */
public final class AttributeBreakdown
{
    /**
     * The synthetic key the attribute's own base is reported under. Not a real modifier: it is the
     * number every modifier is applied to, and it has to appear or the parts do not add up.
     */
    public static final String BASE_KEY = "";

    /** One contributor and what it was worth. */
    public record Entry(@Nonnull String key, @Nullable ModifierOp op, @Nonnull ModifierTarget target, double amount, double contribution)
    {
        /** Whether this is the attribute's base rather than a modifier. */
        public boolean isBase() {
            return op == null;
        }

        /**
         * The part of the key before the first colon, or null when there is none.
         *
         * <p>Deliberately uninterpreted. A caller decides whether {@code "CursedEnergy"} means
         * anything to it, and a key that namespaces something else entirely is that caller's problem
         * to ignore rather than this class's to reject.
         */
        @Nullable
        public String namespace()
        {
            int colon = key.indexOf(':');
            return colon > 0 ? key.substring(0, colon) : null;
        }

        /** The key with its namespace stripped — what a tooltip should print. */
        @Nonnull
        public String localKey()
        {
            int colon = key.indexOf(':');
            return colon > 0 ? key.substring(colon + 1) : key;
        }
    }

    private final int typeIndex;
    private final double value;
    private final List<Entry> entries;

    private AttributeBreakdown(int typeIndex, double value, @Nonnull List<Entry> entries)
    {
        this.typeIndex = typeIndex;
        this.value = value;
        this.entries = entries;
    }

    // ======================== COMPUTATION ========================
    /**
     * Itemises {@code attr}'s current value.
     *
     * <p>Mirrors {@code evaluateValue} phase for phase — BASE modifiers build an effective base, VALUE
     * modifiers build the result, a VALUE override replaces everything after the clamp. The two phases
     * compose the obvious way: a BASE contributor keeps its own amount and is then amplified along
     * with everything else by the VALUE multipliers, so the VALUE multipliers are credited for
     * amplifying the base as well as the additions. That is the honest reading and it is also the one
     * the damage split needs, since a multiplier bought with cursed energy really is amplifying the
     * body underneath it.
     */
    @Nonnull
    public static AttributeBreakdown of(int typeIndex, @Nonnull EntityAttributeValue attr, @Nonnull ModifierOp[] order)
    {
        Map<String, AttributeModifier> modifiers = attr.getModifiers();
        List<Entry> entries = new ArrayList<>(modifiers.size() + 1);

        // ── Phase 1: BASE ──
        Phase basePhase = new Phase(attr.getBase());
        for (Map.Entry<String, AttributeModifier> entry : modifiers.entrySet())
        {
            if (entry.getValue().getTarget() == ModifierTarget.BASE) basePhase.add(entry.getKey(), entry.getValue());
        }
        basePhase.settle(order, entries, ModifierTarget.BASE, BASE_KEY);

        // ── Phase 2: VALUE ──
        // Every phase-1 contributor carries forward as a linear contributor here, which is what makes a
        // VALUE multiplier's credit cover the base as well as the base-phase additions.
        Phase valuePhase = new Phase(0.0);
        for (Entry carried : entries) valuePhase.carry(carried.contribution());
        for (Map.Entry<String, AttributeModifier> entry : modifiers.entrySet())
        {
            if (entry.getValue().getTarget() == ModifierTarget.VALUE) valuePhase.add(entry.getKey(), entry.getValue());
        }
        valuePhase.settle(order, entries, ModifierTarget.VALUE, null);

        double raw = sumOf(entries);

        // A VALUE override is the one thing that does not compose: it replaces the result outright,
        // after the clamp, so nothing before it contributed anything to what the entity actually has.
        AttributeModifier override = valuePhase.override;
        if (override != null)
        {
            entries.clear();
            entries.add(new Entry(valuePhase.overrideKey, ModifierOp.OVERRIDE, ModifierTarget.VALUE,
                    override.getAmount(), override.getAmount()));
            return new AttributeBreakdown(typeIndex, override.getAmount(), entries);
        }

        // The clamp moves the total without belonging to anyone, so it is spread across the
        // contributors rather than shown as a phantom line item. Parts that add up matter more than
        // parts that are individually defensible.
        IAttributeBound bound = attr.getBound();
        double clamped = bound != null ? bound.clamp(raw) : raw;
        if (clamped != raw && raw != 0.0) rescale(entries, clamped / raw);

        entries.sort(Comparator.comparingDouble((Entry e) -> -Math.abs(e.contribution())));
        return new AttributeBreakdown(typeIndex, clamped, entries);
    }

    /**
     * One evaluation phase: a linear part that itemises directly, and a multiplicative part that has
     * to be shared out.
     */
    private static final class Phase
    {
        private final double base;
        private double carried;
        private final List<String> addKeys = new ArrayList<>(4);
        private final List<AttributeModifier> adds = new ArrayList<>(4);
        private final List<String> mulKeys = new ArrayList<>(4);
        private final List<AttributeModifier> muls = new ArrayList<>(4);
        @Nullable private AttributeModifier override;
        private String overrideKey = "";

        Phase(double base) {
            this.base = base;
        }

        /** A contribution settled by an earlier phase, carried in as part of this phase's linear total. */
        void carry(double contribution) {
            this.carried += contribution;
        }

        void add(@Nonnull String key, @Nonnull AttributeModifier modifier)
        {
            switch (modifier.getOp())
            {
                case ADDITIVE -> { addKeys.add(key); adds.add(modifier); }
                case MULTIPLICATIVE -> { mulKeys.add(key); muls.add(modifier); }
                case OVERRIDE -> { override = modifier; overrideKey = key; }
            }
        }

        /**
         * Emits this phase's entries into {@code out}.
         *
         * <p>{@code order} decides whether the additions are inside the multiplications or outside
         * them, exactly as it does in {@code evaluateValue}: with the default ADDITIVE-then-
         * MULTIPLICATIVE order the additions are amplified, and with the reverse they are not.
         */
        void settle(@Nonnull ModifierOp[] order, @Nonnull List<Entry> out, @Nonnull ModifierTarget target,
                    @Nullable String baseKey)
        {
            boolean addsFirst = addsBeforeMultiplies(order);

            double linear = base + carried;
            double addSum = 0.0;
            for (AttributeModifier modifier : adds) addSum += modifier.getAmount();

            double product = 1.0;
            for (AttributeModifier modifier : muls) product *= (1.0 + modifier.getAmount());

            // What the multipliers are applied to, and therefore what they are credited for amplifying.
            double amplified = addsFirst ? linear + addSum : linear;
            double amplification = amplified * (product - 1.0);

            // A BASE-phase override replaces the base outright, so nothing underneath it counts.
            if (target == ModifierTarget.BASE && override != null)
            {
                linear = override.getAmount();
                amplified = addsFirst ? linear + addSum : linear;
                amplification = amplified * (product - 1.0);
                out.add(new Entry(overrideKey, ModifierOp.OVERRIDE, target, override.getAmount(), override.getAmount()));
                override = null;
            }
            else if (baseKey != null && linear != 0.0)
            {
                out.add(new Entry(baseKey, null, target, base, linear));
            }

            for (int i = 0; i < adds.size(); i++)
            {
                double amount = adds.get(i).getAmount();
                if (amount != 0.0) out.add(new Entry(addKeys.get(i), ModifierOp.ADDITIVE, target, amount, amount));
            }

            if (amplification != 0.0) share(amplification, out, target);

            // The additions land outside the multiplication under a reversed order, so they are
            // emitted above at face value and nothing further is owed to them.
        }

        /** Splits the amplification among the multipliers in proportion to their own amounts. */
        private void share(double amplification, @Nonnull List<Entry> out, @Nonnull ModifierTarget target)
        {
            double weightSum = 0.0;
            for (AttributeModifier modifier : muls) weightSum += modifier.getAmount();

            // Mixed signs can cancel to nothing while the product still moved the value, and a zero
            // divisor would drop the amplification on the floor. Magnitude still ranks them sensibly.
            boolean byMagnitude = Math.abs(weightSum) < 1.0e-9;
            if (byMagnitude)
            {
                weightSum = 0.0;
                for (AttributeModifier modifier : muls) weightSum += Math.abs(modifier.getAmount());
            }
            if (Math.abs(weightSum) < 1.0e-9) return;

            for (int i = 0; i < muls.size(); i++)
            {
                double amount = muls.get(i).getAmount();
                double weight = byMagnitude ? Math.abs(amount) : amount;
                if (weight == 0.0) continue;
                out.add(new Entry(mulKeys.get(i), ModifierOp.MULTIPLICATIVE, target, amount,
                        amplification * (weight / weightSum)));
            }
        }

        private static boolean addsBeforeMultiplies(@Nonnull ModifierOp[] order)
        {
            for (ModifierOp op : order)
            {
                if (op == ModifierOp.ADDITIVE) return true;
                if (op == ModifierOp.MULTIPLICATIVE) return false;
            }
            return true;
        }
    }

    private static double sumOf(@Nonnull List<Entry> entries)
    {
        double total = 0.0;
        for (Entry entry : entries) total += entry.contribution();
        return total;
    }

    private static void rescale(@Nonnull List<Entry> entries, double factor)
    {
        for (int i = 0; i < entries.size(); i++)
        {
            Entry entry = entries.get(i);
            entries.set(i, new Entry(entry.key(), entry.op(), entry.target(), entry.amount(),
                    entry.contribution() * factor));
        }
    }

    // ======================== READING ========================
    public int getTypeIndex() {
        return typeIndex;
    }

    /** The attribute's value — what the contributions add up to. */
    public double getValue() {
        return value;
    }

    /** The contributors, largest absolute contribution first. */
    @Nonnull
    public List<Entry> getEntries() {
        return entries;
    }

    /**
     * The fraction of the value contributed by everything whose key carries {@code namespace}, or 0
     * when the value is zero.
     *
     * <p>A fraction rather than an amount because the caller is usually scaling something else by it:
     * a damage number weighted by this attribute is linear in it, so a fraction of the attribute is
     * the same fraction of the hit.
     */
    public double shareOf(@Nullable String namespace)
    {
        if (namespace == null || value == 0.0) return 0.0;
        double share = 0.0;
        for (Entry entry : entries)
        {
            if (namespace.equals(entry.namespace())) share += entry.contribution();
        }
        return share / value;
    }

    /** Every namespace present, in no particular order. For a caller folding all of them at once. */
    @Nonnull
    public List<String> namespaces()
    {
        List<String> out = new ArrayList<>(2);
        for (Entry entry : entries)
        {
            String namespace = entry.namespace();
            if (namespace != null && !out.contains(namespace)) out.add(namespace);
        }
        return out;
    }

    @Override
    public String toString()
    {
        StringBuilder out = new StringBuilder("AttributeBreakdown[").append(value).append(']');
        for (Entry entry : entries)
        {
            out.append("\n  ").append(entry.isBase() ? "(base)" : entry.key())
               .append(" -> ").append(String.format("%.3f", entry.contribution()));
        }
        return out.toString();
    }
}
