package me.antir.abilityframework.builtin.ability7.op;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability7.ext.AbilityExtensions;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import me.antir.abilityframework.builtin.attributes.api.AttributeService;
import me.antir.abilityframework.builtin.attributes.data.EntityAttributeType;
import me.antir.abilityframework.builtin.attributes.data.clamp.IAttributeBound;
import me.antir.abilityframework.builtin.attributes.data.clamp.RangeBound;
import me.antir.abilityframework.data.combat.DamageChannel;
import me.antir.abilityframework.data.combat.DamageComposition;
import me.antir.abilityframework.data.combat.DamageProfile;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalDouble;

/**
 * Terms reading an entity's combat numbers, on any subject ({@code Target.Attribute.Toughness}):
 *
 * <ul>
 * <li>{@code Attribute.<Id>} (its value), {@code Attribute.Base.<Id>}, {@code Attribute.Percent.<Id>} (within its
 *     range bound), {@code Attribute.Min.<Id>} / {@code Attribute.Max.<Id>}, {@code Attribute.Bound.<Key>.<Id>}.
 *     Needs the Attributes sub-plugin; an unknown attribute is a load error.</li>
 * <li>{@code Resist.<Cause>}: how hardened it is against a damage cause, 0 to 1 (its DamageProfile's relative
 *     mitigations; a cause answers for its family). An unknown cause reads 0.</li>
 * </ul>
 */
final class StatTerms
{
    private StatTerms() {}

    private static final byte VALUE = 0, BASE = 1, PERCENT = 2, BOUND = 3;

    private record Attr(int type, byte reader, @Nullable String key) {}

    private static final List<Attr> ATTRS = new ArrayList<>();
    private static final List<String> CAUSES = new ArrayList<>();
    private static int[] causeIndex = new int[0];

    static void register(AbilityExtensions ext)
    {
        ext.term("Attribute", (rest, subject) -> attribute(rest), StatTerms::readAttribute);
        ext.term("Resist", (rest, subject) -> cause(rest), StatTerms::readResist);
        // A host resource (AbilityExtensions.resource) by name; resolved at link, so the host registers it first.
        ext.term("Resource", (rest, subject) -> ext.resourceIndex(rest), (ctx, subject, index) ->
        {
            Ref<EntityStore> who = ctx.subject(subject);
            return who != null && who.isValid() ? ext.resource(index).amount(ctx.access, who) : 0f;
        });
    }

    private static synchronized int attribute(String rest)
    {
        byte reader = VALUE;
        String key = null;
        if (rest.startsWith("Base.")) { reader = BASE; rest = rest.substring(5); }
        else if (rest.startsWith("Percent.")) { reader = PERCENT; rest = rest.substring(8); }
        else if (rest.startsWith("Min.")) { reader = BOUND; key = RangeBound.KEY_MIN; rest = rest.substring(4); }
        else if (rest.startsWith("Max.")) { reader = BOUND; key = RangeBound.KEY_MAX; rest = rest.substring(4); }
        else if (rest.startsWith("Bound."))
        {
            rest = rest.substring(6);
            int dot = rest.indexOf('.');
            if (dot <= 0) return -1;
            reader = BOUND;
            key = rest.substring(0, dot);
            rest = rest.substring(dot + 1);
        }
        // The store is null when the Attributes sub-plugin is disabled; its asset map would throw.
        if (rest.isEmpty() || EntityAttributeType.getAssetStore() == null) return -1;
        int type = EntityAttributeType.getIndex(rest);
        if (type < 0) return -1;
        Attr a = new Attr(type, reader, key);
        int i = ATTRS.indexOf(a);
        if (i >= 0) return i;
        ATTRS.add(a);
        return ATTRS.size() - 1;
    }

    private static float readAttribute(EffectContext ctx, int subject, int index)
    {
        Attr a;
        synchronized (StatTerms.class)
        {
            a = ATTRS.get(index);
        }
        Ref<EntityStore> who = ctx.subject(subject);
        if (who == null || !who.isValid()) return 0f;
        switch (a.reader())
        {
            case BASE:
                return (float) AttributeService.getBase(who, ctx.access, a.type());
            case PERCENT:
            {
                OptionalDouble p = AttributeService.asPercent(who, ctx.access, a.type());
                return p.isPresent() ? (float) p.getAsDouble() : 0f;
            }
            case BOUND:
            {
                IAttributeBound bound = AttributeService.getBound(who, ctx.access, a.type());
                if (bound == null || a.key() == null) return 0f;
                OptionalDouble v = bound.get(a.key());
                return v.isPresent() ? (float) v.getAsDouble() : 0f;
            }
            default:
                return (float) AttributeService.getValue(who, ctx.access, a.type());
        }
    }

    private static synchronized int cause(String id)
    {
        if (id.isEmpty()) return -1;
        int i = CAUSES.indexOf(id);
        if (i >= 0) return i;
        CAUSES.add(id);
        return CAUSES.size() - 1;
    }

    /** Resolved on first read, not at link: the cause store may load after abilities. */
    private static float readResist(EffectContext ctx, int subject, int index)
    {
        Ref<EntityStore> who = ctx.subject(subject);
        if (who == null || !who.isValid()) return 0f;
        int cause;
        synchronized (StatTerms.class)
        {
            if (causeIndex.length < CAUSES.size())
            {
                int[] next = java.util.Arrays.copyOf(causeIndex, CAUSES.size());
                for (int i = causeIndex.length; i < next.length; i++) next[i] = Integer.MIN_VALUE + 1;
                causeIndex = next;
            }
            if (causeIndex[index] == Integer.MIN_VALUE + 1) causeIndex[index] = DamageComposition.indexOf(CAUSES.get(index));
            cause = causeIndex[index];
        }
        if (cause == DamageComposition.ABSENT) return 0f;
        return DamageProfile.resistanceOf(ctx.access, who, cause, DamageChannel.ABSENT);
    }
}
