package me.antir.abilityframework.builtin.ability.data.values.terms;

import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerSignal;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.values.Stage;
import me.antir.abilityframework.builtin.ability.data.values.Term;
import me.antir.abilityframework.data.Tags;
import me.antir.abilityframework.data.combat.CastProvenance;

import javax.annotation.Nullable;

/**
 * {@code From.<something>}: which ability is behind the hit a reaction is answering.
 *
 * <pre>
 * { "Require": "From.arcane.type.domain" }        // anything a domain threw
 * { "Require": "From.Ability.Blade_Shrine" }  // that one technique and no other
 * { "Require": "!From.Self" }                      // not something I did to myself
 * </pre>
 *
 * <table>
 *   <caption>The three forms</caption>
 *   <tr><th>{@code From.<dotted.tag>}</th><td>the ability declared that tag, or one below it</td></tr>
 *   <tr><th>{@code From.Ability.<Id>}</th><td>exactly that ability file</td></tr>
 *   <tr><th>{@code From.Self}</th><td>the reacting entity is the one who cast it</td></tr>
 * </table>
 *
 * <ul>
 * <li>Tags match the expanded declaration, so {@code arcane.type.domain.malevolent} answers
 *     {@code From.arcane.type.domain}.</li>
 * <li>All forms read 0 when no ability is behind the hit (native swing, fall, command); use
 *     {@code Source.Interaction} to ask about those.</li>
 * </ul>
 */
public final class FromTerm implements Term
{
    private static final String ABILITY_PREFIX = "Ability.";
    private static final String SELF = "Self";

    private enum Kind { TAG, ABILITY, SELF }

    public static final Binder BINDER = FromTerm::bind;

    private final Kind kind;
    /** A tag index, an ability index, or unused for {@link Kind#SELF}. */
    private final int id;

    private FromTerm(Kind kind, int id)
    {
        this.kind = kind;
        this.id = id;
    }

    @Nullable
    private static Term bind(String args)
    {
        if (args == null || args.isEmpty()) return null;

        if (SELF.equals(args)) return new FromTerm(Kind.SELF, -1);

        if (args.startsWith(ABILITY_PREFIX))
        {
            String name = args.substring(ABILITY_PREFIX.length());
            if (name.isEmpty()) return null;
            // indexOf, never intern: an unknown ability id is a typo and should not consume a slot.
            AbilityKey key = AbilityKey.find(name);
            return new FromTerm(Kind.ABILITY, key != null && key.isBound() ? key.index() : -1);
        }

        // Tags are interned: a reaction may load before the ability declaring the tag.
        int tag;
        try
        {
            tag = Tags.intern(args);
        }
        catch (RuntimeException | LinkageError e)
        {
            tag = -1;
        }
        return new FromTerm(Kind.TAG, tag);
    }

    @Override
    public Stage getStage() {
        return Stage.TICK;
    }

    @Override
    public float value(AbilityContext context, @Nullable Ref<EntityStore> entityRef)
    {
        MarkerSignal.Signal signal = context.signal();
        CastProvenance provenance = signal != null ? signal.provenance : null;
        if (provenance == null) return 0.0f;

        return switch (this.kind)
        {
            case TAG -> provenance.hasTag(this.id) ? 1.0f : 0.0f;
            case ABILITY -> this.id >= 0 && provenance.abilityId == this.id ? 1.0f : 0.0f;
            case SELF -> isSelf(context, provenance) ? 1.0f : 0.0f;
        };
    }

    /** Compares store and index: {@code Ref} equality is identity, so two refs to one entity differ. */
    private static boolean isSelf(AbilityContext context, CastProvenance provenance)
    {
        Ref<EntityStore> caster = provenance.caster;
        Ref<EntityStore> me = context.getCasterRef();
        if (caster == null || me == null || !caster.isValid() || !me.isValid()) return false;
        return caster.getStore() == me.getStore() && caster.getIndex() == me.getIndex();
    }
}
