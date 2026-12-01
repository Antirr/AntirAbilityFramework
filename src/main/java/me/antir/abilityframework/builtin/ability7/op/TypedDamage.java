package me.antir.abilityframework.builtin.ability7.op;

import com.hypixel.hytale.codec.EmptyExtraInfo;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import it.unimi.dsi.fastutil.ints.Int2FloatMap;
import me.antir.abilityframework.builtin.ability7.Ability7;
import me.antir.abilityframework.builtin.ability7.compile.Linker;
import me.antir.abilityframework.builtin.ability7.runtime.A7DamageSource;
import me.antir.abilityframework.builtin.ability7.runtime.EffectContext;
import me.antir.abilityframework.data.combat.DamageChannel;
import me.antir.abilityframework.data.combat.DamageComposition;
import me.antir.abilityframework.data.combat.DamageProfile;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.List;

/**
 * A hit that says what it is made of: a {@code DamageComposition} ({@code Types}) and the channel it was
 * delivered on ({@code Channel}), dispatched as gen-4's {@code DealDamage} did. The striker's strength on the
 * channel is added to the authored amount, its cause modifiers, emission and primary typing apply, and every
 * part the composition emits is its own engine hit carrying its slice of the composition (so channel-scoped
 * defences and per-cause resistances see each). Written at the flush, after the hook has run.
 */
final class TypedDamage
{
    private TypedDamage() {}

    /** The authored composition, or null for a plain hit (neither key written, or a load error). */
    @Nullable
    static DamageComposition compile(Linker l, @Nullable BsonValue types, @Nullable String channel)
    {
        if ((types == null || types.isNull()) && (channel == null || channel.isEmpty())) return null;
        DamageComposition c;
        if (types != null && !types.isNull())
        {
            try
            {
                c = DamageComposition.CODEC.decode(types, EmptyExtraInfo.EMPTY);
            }
            catch (RuntimeException e)
            {
                l.error("Types: " + e.getMessage());
                return null;
            }
            if (c == null || c.isAuthoredEmpty())
            {
                l.error("Types needs at least one damage cause");
                return null;
            }
            List<String> unknown = c.unknownCauseIds();
            if (!unknown.isEmpty())
            {
                l.error("Types: '" + unknown.get(0) + "' is not a damage cause");
                return null;
            }
        }
        else c = new DamageComposition();
        if (channel != null && !channel.isEmpty())
        {
            String id = l.text(channel);
            if (DamageChannel.getIndex(id) == DamageChannel.ABSENT)
            {
                l.error("'" + id + "' is not a damage channel");
                return null;
            }
            c.setChannelId(id);
        }
        return c;
    }

    /** One typed hit on {@code target} from the running cast, {@code amount} the authored base (may be 0 with a channel). */
    static void queue(EffectContext ctx, Ref<EntityStore> target, int cause, float amount, DamageComposition types) {
        queue(ctx, target, cause, amount, types, ctx.caster);
    }

    /**
     * As above, with the hit CREDITED to {@code credit} (its {@code Damage.Source}) while the caster still
     * supplies the strength, modifiers and decorators. Crediting an orb rather than its sorcerer is how
     * a construct hurts its own owner: the engine cancels a player's damage on a player in a world
     * without PvP, and that includes a player's damage on themselves. No experience follows a credit
     * that is not a learner.
     */
    static void queue(EffectContext ctx, Ref<EntityStore> target, int cause, float amount, DamageComposition types,
                      @Nullable Ref<EntityStore> credit)
    {
        Ref<EntityStore> caster = ctx.caster;
        int ability = ctx.abilityIndex;
        ctx.sinks().witness(target, caster, ability);
        ctx.sinks().later(store -> dispatch(store, target, caster, credit, ability, cause, amount, types));
    }

    private static void dispatch(Store<EntityStore> store, Ref<EntityStore> target, @Nullable Ref<EntityStore> caster,
                                 @Nullable Ref<EntityStore> credit, int ability, int cause,
                                 float amount, DamageComposition types)
    {
        if (target == null || !target.isValid()) return;
        DamageComposition c = types.copy();
        float composed = compose(store, c, caster, amount, cause);
        if (composed > 0f) amount = composed;
        else
        {
            if (amount <= 0f) return;
            // Authored shares split the base; with none, the base is all the verb's cause.
            if (c.applyShares(amount) <= 0f) c.seed(cause, amount);
        }
        DamageProfile profile = caster != null && caster.isValid() ? DamageProfile.of(store, caster) : null;
        c.applyModifiers(profile != null ? profile.modifiers() : null);
        if (profile != null)
        {
            DamageComposition.Emission granted = profile.emission();
            if (granted != null) c.setEmission(granted);
            String typed = profile.primaryCauseId(c.channel());
            if (typed != null) c.forcePrimary(DamageComposition.indexOf(typed));
        }
        for (DamageComposition.Emitted part : c.emit(amount))
        {
            if (part.amount() <= 0f) continue;
            int primary = part.primary() != DamageComposition.ABSENT ? part.primary() : cause;
            Damage.Source src = credit != null && credit.isValid() ? new A7DamageSource(credit, ability) : Damage.NULL_SOURCE;
            Damage d = new Damage(src, primary, part.amount());
            Ability7.extensions().decorateDamage(d, target, caster, ability);
            // After the decorators: the authored set has the final say on what the hit is.
            view(c, part).applyTo(d);
            if (!target.isValid()) return;
            store.invoke(target, d);
        }
    }

    /** The striker's strength on the channel, plus the flat base on top; 0 with no channel or no strength. */
    private static float compose(Store<EntityStore> store, DamageComposition c, @Nullable Ref<EntityStore> caster, float base, int cause)
    {
        int channel = c.channel();
        if (channel == DamageChannel.ABSENT || caster == null || !caster.isValid()) return 0f;
        Int2FloatMap strength = DamageProfile.strengthOf(store, caster, channel);
        if (strength == null) return 0f;
        float total = c.addParts(strength, 1f);
        if (base > 0f)
        {
            float spread = c.addShares(base);
            if (spread <= 0f)
            {
                c.addPart(cause, base);
                spread = base;
            }
            total += spread;
        }
        return total;
    }

    /** What one emitted hit says it is made of: the whole composition for a fused hit, only its own group for a split one. */
    private static DamageComposition view(DamageComposition c, DamageComposition.Emitted part)
    {
        if (part.causes().length >= c.size()) return c;
        DamageComposition v = new DamageComposition();
        v.setPrimaryCauseId(DamageComposition.idOf(part.primary()));
        v.forceChannel(c.channel());
        for (int cause : part.causes())
        {
            float share = c.amountOf(cause);
            if (share > 0f) v.setPart(cause, share);
            else v.add(cause);
        }
        return v;
    }
}
