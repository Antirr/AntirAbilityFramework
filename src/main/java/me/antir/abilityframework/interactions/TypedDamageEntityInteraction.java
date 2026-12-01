package me.antir.abilityframework.interactions;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.server.DamageEntityInteraction;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.data.combat.InteractionDamageHandoff;
import me.antir.abilityframework.data.combat.DamageComposition;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * The engine's damage interaction, with a {@link DamageComposition} set on it.
 *
 * <pre>
 * {
 *   "Type": "TypedDamageEntity",
 *   "DamageCalculator": { "Class": "Melee", "BaseDamage": { "Physical": 6 } },
 *   "DamageTypes": { "Causes": [ "Slashing", "Fire" ] }
 * }
 *
 * {
 *   "Type": "TypedDamageEntity",
 *   "DamageTypes": { "Channel": "Weapon" },
 *   "DamageScale": 1.2
 * }
 * </pre>
 *
 * <p>Everything {@code DamageEntityInteraction} does, it still does — the calculator, the angled and
 * targeted damage tables, the knockback, the stat-on-hit rows, the packet the client receives. This
 * adds two things.
 *
 * <p>First, the hits it swings are TAGGED, so a single number can be slashing and fire at once
 * instead of the engine's alternative, which is to author {@code BaseDamage} with two causes and get
 * two separate damage events for one swing.
 *
 * <h2>Second: a CHANNEL makes the hit worth the wielder</h2>
 * Naming one opts the move out of its own calculator's arithmetic. The blow becomes the sum of every
 * contribution the wielder's {@code DamageProfile} declares for that channel — the body curve, the
 * tool attribute, a stance — times {@code DamageScale}, which is this move's own weight and the exact
 * counterpart of a combat card's {@code CardMult}. The number the calculator produced is REPLACED, not
 * added to: a weapon's base damage already reaches the Weapon channel through the tool attribute, and
 * counting both would pay for the blade twice.
 *
 * <p>Saying nothing about a channel leaves the calculator in charge, so every existing move keeps its
 * numbers exactly.
 *
 * <h2>Why the tag is not attached here</h2>
 * It cannot be. The parent builds and dispatches its events inside a private method under a private
 * meta key, and the dispatch happens before this class gets control back — by then every reduction
 * system has already seen an untagged hit. So the window is opened around {@code super.tick0} and
 * {@code DamageCompositionSystem} does the attaching from inside it. {@link InteractionDamageHandoff} carries the
 * rest of that reasoning.
 *
 * <h2>When nothing is authored</h2>
 * The interaction falls through to the held weapon's own {@code "DamageTypes"} item extension, which
 * is the default for every hit anyway — so a move that wants the weapon's nature says nothing, and
 * one that wants to override the flavour for a single swing says it here. Authoring both fuses them:
 * the interaction's tags and the weapon's tags union, and the interaction's {@code Primary} policy
 * decides what the hit reads as.
 */
public class TypedDamageEntityInteraction extends DamageEntityInteraction
{
    public static final BuilderCodec<TypedDamageEntityInteraction> CODEC = BuilderCodec.builder(
                    TypedDamageEntityInteraction.class, TypedDamageEntityInteraction::new, DamageEntityInteraction.CODEC)
            .documentation("Damages the target entity, tagging the hit with a set of damage causes.")
            .appendInherited(
                    new KeyedCodec<>("DamageTypes", DamageComposition.CODEC),
                    (interaction, value) -> interaction.damageTypes = value,
                    interaction -> interaction.damageTypes,
                    (interaction, parent) -> interaction.damageTypes = parent.damageTypes)
            .documentation("Causes every hit from this interaction counts as. Fuses with the held weapon's own set. A \"Channel\" inside it also makes the hit WORTH the wielder's strength on that channel, in place of the calculator's own number.")
            .add()
            .appendInherited(
                    new KeyedCodec<>("DamageScale", Codec.FLOAT),
                    (interaction, value) -> interaction.damageScale = value != null ? value : 1f,
                    interaction -> interaction.damageScale,
                    (interaction, parent) -> interaction.damageScale = parent.damageScale)
            .documentation("This move's own weight, multiplying the channel strength above. Ignored unless DamageComposition names a Channel — the interaction's answer to a combat card's CardMult.")
            .add()
            .build();

    @Nullable
    protected DamageComposition damageTypes;

    protected float damageScale = 1f;

    @Override
    protected void tick0(boolean firstRun, float time, @Nonnull InteractionType type,
                         @Nonnull InteractionContext context, @Nonnull CooldownHandler cooldownHandler)
    {
        // A CHANNEL alone is enough to arm. A move that says only how it is delivered is opting into
        // being worth the wielder's strength on that channel, which is the whole of what it wanted to
        // say — and testing emptiness alone would drop it without a word.
        boolean says = this.damageTypes != null
            && (!this.damageTypes.isEmpty() || this.damageTypes.channel() != DamageComposition.ABSENT);
        if (!says)
        {
            super.tick0(firstRun, time, type, context, cooldownHandler);
            return;
        }

        // The OWNING entity, not the acting one: a projectile's hits are sourced to whoever fired it,
        // and that is the ref the damage system matches the armed tag against.
        Ref<EntityStore> owner = context.getOwningEntity();
        InteractionDamageHandoff.Pending previous = InteractionDamageHandoff.begin(owner, this.damageTypes, this.damageScale);
        try
        {
            super.tick0(firstRun, time, type, context, cooldownHandler);
        }
        finally
        {
            InteractionDamageHandoff.end(previous);
        }
    }

    @Nullable
    public DamageComposition getDamageComposition() {
        return damageTypes;
    }
}
