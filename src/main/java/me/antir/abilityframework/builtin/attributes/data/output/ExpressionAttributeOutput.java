package me.antir.abilityframework.builtin.attributes.data.output;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.logger.HytaleLogger;
import me.antir.abilityframework.builtin.ability3.data.expr.Expr;
import me.antir.abilityframework.builtin.attributes.data.AttributeModifier;
import me.antir.abilityframework.builtin.attributes.data.AttributeModifier.ModifierOp;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeType;

import javax.annotation.Nonnull;

/**
 * The non-linear sibling of {@link AttributeTypeOutput}: when the source attribute changes,
 * applies {@code Expr(value)} as a modifier on another {@link EntityAttributeType}. For curved
 * derivations a linear {@code (value + offset) × scale} can't express — soft caps, hockey-stick
 * ramps, diminishing returns — authored right on the source attribute's asset:
 *
 * <pre>"Effects": [ { "Type": "Expression", "Target": "Damage",
 *   "Expr": "min(0.57 * value + 1.13, 0.24 * value + 3.0) + value * value * 0.05" } ]</pre>
 *
 * <p>{@code value} is the source attribute's new effective value; the {@link Expr} language's
 * functions (min/max/clamp/pow/sqrt/lerp/...) are available. Parsed once at decode; evaluated
 * only when the source actually changes. Replacing by key is idempotent; cascade depth is
 * naturally 1 (same putModifier contract as the linear output).
 */
public class ExpressionAttributeOutput implements IAttributeOutput
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();
    private static final String[] VARS = {"value"};

    public static final BuilderCodec<ExpressionAttributeOutput> CODEC = BuilderCodec
            .builder(ExpressionAttributeOutput.class, ExpressionAttributeOutput::new)
            .append(new KeyedCodec<>("Target", Codec.STRING),
                    (o, v) -> o.target = v != null ? v : "", o -> o.target)
            .documentation("The EntityAttributeType the derived modifier lands on.").add()
            .append(new KeyedCodec<>("Expr", Codec.STRING, true),
                    (o, v) -> o.expression = v != null ? v : "", o -> o.expression)
            .documentation("Formula over the source attribute's new effective value, as \"value\" (e.g. \"min(2 * value, 10 + value)\").").add()
            .append(new KeyedCodec<>("CalculationType", ModifierOp.CODEC),
                    (o, v) -> o.op = v != null ? v : ModifierOp.ADDITIVE, o -> o.op)
            .documentation("How the derived amount applies to the target (default Additive).").add()
            .afterDecode(ExpressionAttributeOutput::parse)
            .build();

    private String expression = "";
    private String target = "";
    private ModifierOp op = ModifierOp.ADDITIVE;

    private transient Expr parsed;

    private void parse()
    {
        // Expr is an optional key on the codec; an absent/blank formula is an unconfigured
        // output (the default template the registry round-trips at load lands here), not an
        // error. Treat it as a silent no-op rather than logging SEVERE on every launch.
        if (expression == null || expression.isBlank())
        {
            parsed = null;
            return;
        }
        try
        {
            parsed = Expr.parse(expression, VARS);
        }
        catch (IllegalArgumentException e)
        {
            parsed = null;
            LOGGER.at(java.util.logging.Level.SEVERE).log("Expression output '%s' failed to parse: %s", expression, e.getMessage());
        }
    }

    @Override
    public void apply(@Nonnull AttributeOutputContext ctx)
    {
        if (parsed == null) return;
        int targetIndex = EntityAttributeType.getIndexOrDefault(target, -1);
        if (targetIndex < 0) return;

        double amount = parsed.eval(new double[] {ctx.newValue});
        // KEEP — see AttributeTypeOutput#apply: outputs fire on source change only, so a death wipe
        // would strand the target at its base.
        ctx.map.putModifier(targetIndex, ctx.outputKey(),
                new AttributeModifier(amount, op, AttributeModifier.ModifierTarget.VALUE, AttributeModifier.PersistenceType.KEEP));
        // The target's pending change is recorded by putModifier; AttributeChangeSystem fires its
        // AttributeChangedEvent next tick. No inline event firing here.
    }

    @Override
    public void remove(@Nonnull AttributeOutputContext ctx)
    {
        int targetIndex = EntityAttributeType.getIndexOrDefault(target, -1);
        if (targetIndex < 0) return;
        ctx.map.removeModifier(targetIndex, ctx.outputKey());
    }
}
