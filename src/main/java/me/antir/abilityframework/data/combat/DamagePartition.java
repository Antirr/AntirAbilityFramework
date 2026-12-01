package me.antir.abilityframework.data.combat;

import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.builtin.attributes.components.EntityAttributeMap;
import it.unimi.dsi.fastutil.ints.Int2FloatMap;
import me.antir.abilityframework.builtin.attributes.data.AttributeBreakdown;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;

/**
 * Divides a hit by where the striker's strength came from.
 *
 * <p>A combat card deals {@code "@damage * Attribute.MeleeDamage * @cardMult"} and calls it physical.
 * That is true of the body swinging it and untrue of the cursed energy reinforcing it, and the card
 * is exactly the wrong place to fix that: it does not know cursed energy exists, and every card, tool
 * moveset and creature attack would have to learn.
 *
 * <p>So the division is read off the attacker instead, by one of two paths.
 *
 * <h2>Declared, and preferred</h2>
 * A publisher that knows what it contributed says so: a {@code DamageProfile.Contribution} names a
 * channel, a cause and an amount, and the amounts for a channel sum to that channel's strength. The
 * hit is linear in that strength, so each contribution's fraction of the total is its fraction of the
 * hit. Nothing is inferred and nothing can be renamed out from under it.
 *
 * <h2>Inferred, as the fallback</h2>
 * For everything that has not migrated. Two facts make it exact rather than a guess:
 *
 * <ol>
 *   <li>The compiled amount knows which attribute weighted it. A {@link Value} is
 *       {@code base + Σ coeff × term}, bound at link, so {@link Value#weightingAttribute} is a
 *       static reading and the card still says nothing. A term is allowed to be a PRODUCT — which is
 *       what {@code "@damage * Attribute.MeleeDamage * @cardMult"} actually compiles to, since a
 *       param is a term rather than a constant — so that reading recurses through one.</li>
 *   <li>{@link AttributeBreakdown} itemises that attribute into contributions that sum to it exactly,
 *       and a modifier whose key is namespaced with a damage cause
 *       ({@code "CursedEnergy:reinforce_flat"}) declares which one it is. The attribute asset
 *       predeclares nothing: a modifier nobody ever grants costs nothing and is named nowhere.</li>
 * </ol>
 *
 * <p>The step between them is that the hit is LINEAR in the attribute. {@code coeff × A} of the
 * number came from A, so a namespace holding a fraction of A holds that same fraction of
 * {@code coeff × A}. Anything the amount did not get from A — a flat base, a second term — stays
 * whole under the hit's own cause, which is the right answer: the attribute had nothing to do with it.
 *
 * <h2>What a namespace has to be</h2>
 * A real {@link com.hypixel.hytale.server.core.modules.entity.damage.DamageCause}. Keys carry colons
 * for other reasons — an attribute output keys itself {@code "attr:Toughness:out:0"} — and requiring
 * the namespace to name a cause is what keeps those from being read as damage types. It also means
 * the convention costs nothing to adopt and nothing to ignore.
 */
public final class DamagePartition
{
    private DamagePartition() {}

    /**
     * Re-partitions {@code composition} by the caster's attribute breakdown.
     *
     * <p>Does nothing at all in the ordinary case — no attribute weighting the amount, or no
     * namespaced modifier on it — which is the point: a fighter with nothing cursed about them deals
     * exactly the hit the card wrote, through the same code path, with one component read to find out.
     *
     * @param amountValue the compiled amount, for the attribute it was weighted by
     * @param amount      what that value actually resolved to for this hit
     */
    public static void partition(@Nonnull DamageComposition composition, @Nonnull AbilityContext ctx, @Nullable Value amountValue, float amount)
    {
        if (amountValue == null || amount <= 0.0f) return;

        int attribute = amountValue.weightingAttribute();
        if (attribute < 0) return;

        ComponentAccessor<EntityStore> accessor = ctx.getStore();
        Ref<EntityStore> caster = ctx.getCasterRef();
        if (accessor == null || caster == null || !caster.isValid()) return;

        EntityAttributeMap attributes = accessor.getComponent(caster, EntityAttributeMap.getComponentType());
        if (attributes == null) return;

        int from = composition.primaryIndex();
        if (from == DamageComposition.ABSENT) return;

        // How much of the hit this attribute is responsible for. Usually all of it — a card is a bare
        // product — but a value with a flat base has a part the attribute never touched, and that part
        // is not anyone's to retype. Computed once, because both paths below divide the same number.
        double strength = attributes.getValue(attribute);
        float weighted = (float) (amountValue.weightingCoefficient(ctx) * strength);
        if (weighted <= 0.0f) return;
        if (weighted > amount) weighted = amount;

        // DECLARED first. A publisher that said what it contributed, on which channel and under which
        // cause, has answered this question outright, and an answer beats a reconstruction.
        if (partitionByProfile(composition, DamageProfile.of(accessor, caster), from, weighted, strength)) return;

        // INFERRED, for everything that has not moved yet: itemise the attribute and read a damage
        // cause off each contributor's key namespace. Kept because it is what every unmigrated
        // publisher still relies on, and it costs nothing on a fighter with no namespaced modifier.
        AttributeBreakdown breakdown = attributes.breakdown(attribute);
        if (breakdown == null) return;

        List<String> namespaces = breakdown.namespaces();
        if (namespaces.isEmpty()) return;

        for (String namespace : namespaces)
        {
            int cause = DamageComposition.indexOf(namespace);
            if (cause == DamageComposition.ABSENT || cause == from) continue;

            float share = (float) breakdown.shareOf(namespace);
            if (share <= 0.0f) continue;

            composition.repartition(from, cause, weighted * share);
        }
    }

    /**
     * Divides {@code weighted} by what the striker's {@link DamageProfile} says this channel's
     * strength is made of.
     *
     * <p>The contributions are in the channel's own units, so each one's fraction of the channel's
     * STRENGTH is its fraction of the hit — the same linearity argument the inferred path rests on,
     * with the shares stated instead of recovered. Nothing is ADDED here: the magnitude already
     * arrived through the amount, and these only decide how it splits.
     *
     * <h2>The denominator is the strength, not the sum of what was declared</h2>
     * That is what makes declaring incremental rather than all-or-nothing. Anything nobody has
     * claimed stays under the hit's own cause, so a channel with one cursed contribution and nothing
     * else written down splits correctly instead of being retyped whole — which is what dividing by
     * the declared sum would have done. It also means each publisher can move over on its own without
     * the ones beside it having to move first.
     *
     * @param strength the channel's full value, which the contributions are shares OF
     * @return whether the profile had something to say, so the caller can skip the fallback
     */
    private static boolean partitionByProfile(@Nonnull DamageComposition composition, @Nullable DamageProfile profile, int from, float weighted, double strength)
    {
        if (profile == null || strength <= 0.0) return false;

        Int2FloatMap shares = profile.sharesFor(composition.channel());
        if (shares == null || shares.isEmpty()) return false;

        for (Int2FloatMap.Entry entry : shares.int2FloatEntrySet())
        {
            int cause = entry.getIntKey();
            // The hit's own cause is already what the unclaimed remainder is, so a contribution
            // naming it has nothing to move. Declaring it is still worth doing: a profile readback
            // wants to print the physical half, and only a declared share can be printed.
            if (cause == from) continue;

            float share = entry.getFloatValue();
            if (share <= 0.0f) continue;

            composition.repartition(from, cause, (float) (weighted * (share / strength)));
        }
        // True even when every share named the hit's own cause and nothing moved. That IS the answer
        // — "all of it is what it already said it was" — and letting the inferred path run after it
        // would re-derive a different one off modifier keys the publisher has already superseded.
        return true;
    }
}
