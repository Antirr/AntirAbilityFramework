package me.antir.abilityframework.builtin.ability.data.values.terms;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.values.Stage;
import me.antir.abilityframework.builtin.ability.data.values.Term;
import me.antir.abilityframework.builtin.attributes.api.AttributeService;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeType;
import me.antir.abilityframework.builtin.attributes.data.clamp.IAttributeBound;
import me.antir.abilityframework.builtin.attributes.data.clamp.RangeBound;

import javax.annotation.Nullable;
import java.util.OptionalDouble;

/**
 * Reads a progression attribute from the Attributes sub-plugin (the attribute-layer sibling of
 * {@link StatTerm}). The name binds once at link to an index. Caster forms settle at
 * {@link Stage#CAST}; target forms re-read per victim.
 *
 * <pre>
 *   Attribute.CursedEnergy                the caster's current value       Stage.CAST
 *   Attribute.Base.CursedEnergy           base, ignoring live modifiers    Stage.CAST
 *   Attribute.Percent.CursedEnergy        fraction of its range, 0..1      Stage.CAST
 *   Attribute.Min.CursedEnergy            its bound's floor                 Stage.CAST
 *   Attribute.Max.CursedEnergy            its bound's ceiling               Stage.CAST
 *   Attribute.Bound.Softcap.Toughness     any other number a bound exposes Stage.CAST
 *   Attribute.Target.Toughness            the victim's current value       Stage.TARGET
 *   Attribute.Target.Percent.Health       the victim's fraction, 0..1      Stage.TARGET
 * </pre>
 *
 * <p>{@link AttributeService} works in double; this is the one place it narrows to float.
 */
public final class AttributeTerm implements Term
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    private static final String TARGET_PREFIX = "Target.";
    private static final String BASE_PREFIX = "Base.";
    private static final String PERCENT_PREFIX = "Percent.";
    private static final String BOUND_PREFIX = "Bound.";
    private static final String MIN_PREFIX = "Min.";
    private static final String MAX_PREFIX = "Max.";

    private static final byte READ_VALUE = 0;
    private static final byte READ_BASE = 1;
    private static final byte READ_PERCENT = 2;
    private static final byte READ_BOUND = 3;

    public static final Binder BINDER = AttributeTerm::bind;

    private final int typeIndex;
    private final boolean readTarget;
    private final byte reader;
    /** Which of the bound's own numbers to read; null unless {@link #reader} is {@link #READ_BOUND}. */
    @Nullable
    private final String boundKey;
    private final Stage stage;

    private AttributeTerm(int typeIndex, boolean readTarget, byte reader, @Nullable String boundKey)
    {
        this.typeIndex = typeIndex;
        this.readTarget = readTarget;
        this.reader = reader;
        this.boundKey = boundKey;
        this.stage = readTarget ? Stage.TARGET : Stage.CAST;
    }

    /**
     * The caster attribute this term reads live, or {@code -1}. Only the plain {@code Attribute.Name}
     * form answers; the damage layer uses it to learn which attribute weighted an amount.
     */
    public int casterAttributeIndex() {
        return !readTarget && reader == READ_VALUE ? typeIndex : -1;
    }

    /** Null (a link error) for an undeclared attribute or when the Attributes sub-plugin is absent. */
    @Nullable
    private static Term bind(String args)
    {
        boolean readTarget = args.startsWith(TARGET_PREFIX);
        String rest = readTarget ? args.substring(TARGET_PREFIX.length()) : args;

        byte reader = READ_VALUE;
        String boundKey = null;
        if (rest.startsWith(BASE_PREFIX))
        {
            reader = READ_BASE;
            rest = rest.substring(BASE_PREFIX.length());
        }
        else if (rest.startsWith(PERCENT_PREFIX))
        {
            reader = READ_PERCENT;
            rest = rest.substring(PERCENT_PREFIX.length());
        }
        else if (rest.startsWith(MIN_PREFIX))
        {
            reader = READ_BOUND;
            boundKey = RangeBound.KEY_MIN;
            rest = rest.substring(MIN_PREFIX.length());
        }
        else if (rest.startsWith(MAX_PREFIX))
        {
            reader = READ_BOUND;
            boundKey = RangeBound.KEY_MAX;
            rest = rest.substring(MAX_PREFIX.length());
        }
        else if (rest.startsWith(BOUND_PREFIX))
        {
            // Bound.<Key>.<Name>: the key is whatever the bound exposes, so custom bounds work too.
            rest = rest.substring(BOUND_PREFIX.length());
            int dot = rest.indexOf('.');
            if (dot <= 0) return null;
            reader = READ_BOUND;
            boundKey = rest.substring(0, dot);
            rest = rest.substring(dot + 1);
        }
        if (rest.isEmpty()) return null;

        // Store is null when the Attributes sub-plugin is disabled; its asset map would throw.
        if (EntityAttributeType.getAssetStore() == null) return null;

        int typeIndex = EntityAttributeType.getIndex(rest);
        if (typeIndex < 0) return null;

        if (reader == READ_BOUND) warnIfBoundCannotAnswer(rest, boundKey);
        return new AttributeTerm(typeIndex, readTarget, reader, boundKey);
    }

    /**
     * Warns when the declared bound cannot answer the key (the read would silently be 0). Not a link
     * failure because {@link AttributeService#setBound} may install a bound at runtime.
     */
    private static void warnIfBoundCannotAnswer(String attributeId, @Nullable String key)
    {
        EntityAttributeType type = EntityAttributeType.get(attributeId);
        if (type == null || key == null) return;

        IAttributeBound declared = type.getBound();
        if (declared == null)
        {
            LOGGER.atWarning().log("attribute '%s' declares no Bound, so a '%s' read of it is 0"
                + " unless something installs one at runtime", attributeId, key);
            return;
        }
        if (declared.get(key).isEmpty())
        {
            LOGGER.atWarning().log("attribute '%s' has a %s bound, which exposes no '%s' — that"
                + " read is 0 unless the bound is replaced at runtime",
                attributeId, declared.getClass().getSimpleName(), key);
        }
    }

    @Override
    public Stage getStage() {
        return this.stage;
    }

    @Override
    public float value(AbilityContext context, @Nullable Ref<EntityStore> entityRef)
    {
        Ref<EntityStore> subject = Term.subject(context, this.readTarget, entityRef);
        if (!subject.isValid()) return 0.0f;

        switch (this.reader)
        {
            case READ_BASE:
                return (float) AttributeService.getBase(subject, context.getStore(), this.typeIndex);
            case READ_PERCENT:
            {
                // Empty (reads 0) for an attribute with no range bound.
                OptionalDouble percent = AttributeService.asPercent(subject, context.getStore(), this.typeIndex);
                return percent.isPresent() ? (float) percent.getAsDouble() : 0.0f;
            }
            case READ_BOUND:
            {
                // Asked of the bound instance, not its class: bounds are a codec-map extension point.
                IAttributeBound bound = AttributeService.getBound(subject, context.getStore(), this.typeIndex);
                if (bound == null || this.boundKey == null) return 0.0f;
                OptionalDouble value = bound.get(this.boundKey);
                return value.isPresent() ? (float) value.getAsDouble() : 0.0f;
            }
            default:
                return (float) AttributeService.getValue(subject, context.getStore(), this.typeIndex);
        }
    }
}
