package me.antir.abilityframework.builtin.attributes.data.output;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.logger.HytaleLogger;
import it.unimi.dsi.fastutil.objects.Object2DoubleMap;
import it.unimi.dsi.fastutil.objects.Object2DoubleOpenHashMap;
import me.antir.abilityframework.builtin.ability3.data.expr.Expr;
import me.antir.abilityframework.builtin.attributes.data.AttributeBreakdown;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeType;
import me.antir.abilityframework.data.combat.DamageProfile;
import me.antir.abilityframework.data.combat.DamageComposition;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;

/**
 * Declares how much of a {@code DamageChannel}'s strength this attribute is, and under which
 * {@code DamageCause}.
 *
 * <pre>"Effects": [
 *   { "Type": "Damage", "Channel": "Unarmed", "Cause": "Physical",
 *     "Expr": "min(0.57 * value + 1.13, 0.24 * value + 3.0) + value * value * 0.0276" },
 *   { "Type": "Damage", "Channel": "Weapon", "Cause": "Physical", "Scale": 0.25 } ]</pre>
 *
 * <p>The sibling of {@link AttributeTypeOutput} and {@link ExpressionAttributeOutput}. Those two move
 * a number onto ANOTHER attribute; this one publishes into the shared {@code DamageProfile}, which is
 * where a channel's strength now lives. A hit delivered on this channel is worth the sum of every
 * contribution granted for it, so what is authored here is not a description of a magnitude that
 * arrived elsewhere — it IS the magnitude.
 *
 * <h2>An attribute feeding a channel is a fact about the ATTRIBUTE</h2>
 * Which is why it is stated here and nowhere else. {@code DamageChannel} knows nothing about
 * attributes: a channel says how a blow was delivered, and that {@code MeleeDamage} happens to be
 * what an unarmed blow is worth belongs to {@code MeleeDamage}. The plainest use of this output is
 * therefore an attribute publishing its own live value into its channel:
 *
 * <pre>"Effects": [ { "Type": "Damage", "Channel": "Unarmed" } ]</pre>
 *
 * <h2>Cause, or the breakdown</h2>
 * Naming a {@code Cause} grants the whole amount under it — right for a source that is one thing, such
 * as the Toughness body curve, which is physical however it is modified.
 *
 * <p>OMITTING it turns on SPLIT mode, which is what an attribute carrying other people's modifiers
 * needs. The source attribute is itemised through {@link AttributeBreakdown} and every contributor
 * whose modifier key is namespaced with a real {@code DamageCause} ({@code "Blood:frs_mult"},
 * {@code "CursedEnergy:reinforce_flat"}) is granted under that cause; everything else, the base
 * included, falls to {@code Default}. A namespace that names no cause is not one — an attribute output
 * keys itself {@code attr:Toughness:out:0}, which must not read as a damage type.
 *
 * <p>Split mode only makes sense over the attribute's own value, so it ignores {@code Expr} /
 * {@code Scale} / {@code Offset}: a curve applied to the value would have no defensible way to divide
 * itself among the contributors underneath it.
 *
 * <h2>Name a LEAF channel</h2>
 * A contribution carries a magnitude, and sibling channels carry different ones — the unarmed curve
 * and the tool curve off this same attribute are not the same number. Naming their shared parent
 * would apply one to the other. The parent is for grants with no magnitude of their own.
 *
 * <p>Granted under the output's own key, so re-applying replaces rather than stacks, and
 * {@link #remove} lifts exactly what this output added. Contributions are not persisted: an output
 * re-applies whenever its source attribute next changes, and on join / respawn / NPC spawn through
 * {@code AttributeService.reseedOutputs}; the attribute itself is saved.
 */
public class DamageContributionOutput implements IAttributeOutput
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();
    private static final String[] VARS = {"value"};

    /** What split mode calls everything no modifier key claimed. The root of the cause hierarchy. */
    private static final String DEFAULT_CAUSE = "Physical";

    public static final BuilderCodec<DamageContributionOutput> CODEC = BuilderCodec
            .builder(DamageContributionOutput.class, DamageContributionOutput::new)
            .append(new KeyedCodec<>("Channel", Codec.STRING),
                    (o, v) -> o.channel = v, o -> o.channel)
            .documentation("The DamageChannel this share belongs to. Omit for every channel.").add()
            .append(new KeyedCodec<>("Cause", Codec.STRING),
                    (o, v) -> o.cause = v != null ? v : "", o -> o.cause)
            .documentation("The DamageCause the whole amount counts as (e.g. \"Physical\", \"CursedEnergy\"). OMIT to split the attribute by its modifier keys' damage-cause namespaces instead, with the remainder under Default.").add()
            .append(new KeyedCodec<>("Default", Codec.STRING),
                    (o, v) -> o.defaultCause = v != null ? v : "", o -> o.defaultCause)
            .documentation("Split mode only: the cause everything no modifier key claimed counts as (default \"Physical\").").add()
            .append(new KeyedCodec<>("Expr", Codec.STRING),
                    (o, v) -> o.expression = v != null ? v : "", o -> o.expression)
            .documentation("Formula over the attribute's new value, as \"value\". Takes precedence over Scale/Offset.").add()
            .append(new KeyedCodec<>("Scale", Codec.DOUBLE),
                    (o, v) -> o.scale = v != null ? v : 1.0, o -> o.scale)
            .documentation("Linear form: the share is (value + Offset) x Scale. Ignored when Expr is written.").add()
            .append(new KeyedCodec<>("Offset", Codec.DOUBLE),
                    (o, v) -> o.offset = v != null ? v : 0.0, o -> o.offset).add()
            .afterDecode(DamageContributionOutput::parse)
            .build();

    private String channel;
    private String cause = "";
    private String defaultCause = "";
    private String expression = "";
    private double scale = 1.0;
    private double offset = 0.0;

    private transient Expr parsed;

    private void parse()
    {
        // Blank is the unconfigured default the registry round-trips at load, not an error: an output
        // with no Expr falls through to the linear Scale/Offset form, which is a complete answer.
        if (expression == null || expression.isBlank())
        {
            parsed = null;
            return;
        }
        try
        {
            parsed = Expr.parse(expression, VARS);
        }
        catch (IllegalArgumentException failure)
        {
            parsed = null;
            LOGGER.at(java.util.logging.Level.SEVERE)
                .log("Damage contribution output '%s' failed to parse: %s", expression, failure.getMessage());
        }
    }

    @Override
    public void apply(@Nonnull AttributeOutputContext ctx)
    {
        DamageProfile.Contribution[] contributions =
            cause == null || cause.isEmpty() ? split(ctx) : whole(ctx);

        // A contribution of nothing is not a contribution. Revoking rather than granting zero keeps
        // the profile's readback honest: a channel this attribute no longer feeds should vanish from
        // a breakdown rather than sit in it reading 0.
        if (contributions.length == 0)
        {
            DamageProfile.revoke(ctx.store, ctx.ref, ctx.outputKey());
            return;
        }
        DamageProfile.grant(ctx.store, ctx.ref, ctx.outputKey(), DamageProfile.Grant.contributing(contributions));
    }

    /** One cause named outright: the curve, or the linear form, granted whole. */
    @Nonnull
    private DamageProfile.Contribution[] whole(@Nonnull AttributeOutputContext ctx)
    {
        double amount = parsed != null ? parsed.eval(new double[] {ctx.newValue}) : (ctx.newValue + offset) * scale;
        return amount > 0.0
            ? new DamageProfile.Contribution[] { new DamageProfile.Contribution(channel, cause, (float) amount) }
            : DamageProfile.Contribution.EMPTY_ARRAY;
    }

    /**
     * The attribute's own value, divided by what each modifier on it declared itself to be.
     *
     * <p>The contributions of an {@link AttributeBreakdown} sum to the value exactly, so grouping them
     * by namespace divides the value exactly — no remainder to reconcile and no rounding to explain.
     * A negative group is dropped rather than granted: a debuff keyed into a cause means "less of the
     * hit is that", not "the hit contains negative fire", and letting one through would make a channel
     * total that no longer matches the parts under it.
     */
    @Nonnull
    private DamageProfile.Contribution[] split(@Nonnull AttributeOutputContext ctx)
    {
        AttributeBreakdown breakdown = ctx.map.breakdown(EntityAttributeType.getIndex(ctx.sourceType.getId()));
        if (breakdown == null || !(breakdown.getValue() > 0.0)) return DamageProfile.Contribution.EMPTY_ARRAY;

        String fallback = defaultCause == null || defaultCause.isEmpty() ? DEFAULT_CAUSE : defaultCause;
        Object2DoubleMap<String> byCause = new Object2DoubleOpenHashMap<>(3);
        for (AttributeBreakdown.Entry entry : breakdown.getEntries())
        {
            // Only a namespace naming a real cause is a damage type — an attribute output keys itself
            // "attr:Toughness:out:0", which namespaces nothing of the sort.
            String namespace = entry.namespace();
            boolean typed = namespace != null && DamageComposition.indexOf(namespace) != DamageComposition.ABSENT;
            byCause.mergeDouble(typed ? namespace : fallback, entry.contribution(), Double::sum);
        }

        List<DamageProfile.Contribution> out = new ArrayList<>(byCause.size());
        for (Object2DoubleMap.Entry<String> entry : byCause.object2DoubleEntrySet())
        {
            if (entry.getDoubleValue() > 0.0)
                out.add(new DamageProfile.Contribution(channel, entry.getKey(), (float) entry.getDoubleValue()));
        }
        return out.toArray(DamageProfile.Contribution.EMPTY_ARRAY);
    }

    @Override
    public void remove(@Nonnull AttributeOutputContext ctx)
    {
        DamageProfile.revoke(ctx.store, ctx.ref, ctx.outputKey());
    }
}
