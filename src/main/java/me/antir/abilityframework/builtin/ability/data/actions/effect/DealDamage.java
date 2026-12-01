package me.antir.abilityframework.builtin.ability.data.actions.effect;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.Fields;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.cast.CastDamage;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.data.combat.DamageComposition;
import me.antir.abilityframework.data.combat.IDamageMetadata;
import org.bson.BsonDocument;

import javax.annotation.Nullable;
import java.util.Map;

/**
 * Deals one hit to one subject (default: the loop's target). Area hits are a {@code Query} plus
 * {@code ForEach} around this.
 *
 * <pre>
 * { "DealDamage": { "Amount": "6 + 2 * Level" } }
 * { "DealDamage": { "Amount": "@Impact", "Cause": "Physical", "Target": "Caster" } }
 * { "DealDamage": { "Amount": 12, "Types": [ "Slashing", "Fire" ] } }
 * { "DealDamage": { "Scale": "@cardMult", "Cause": "Physical", "Channel": "Unarmed" } }
 * { "DealDamage": { "Amount": 12, "Metadata": { "CursedDamage": { "Nature": "cursed" } } } }
 * </pre>
 *
 * <ul>
 * <li>{@code "Amount"}: base damage. Needs this or a {@code Channel} (load error otherwise).</li>
 * <li>{@code "Channel"}: a {@code DamageChannel}, how the blow was delivered. The striker's
 *     {@code DamageProfile} adds its strength on that channel (offence is per channel, defence per
 *     cause).</li>
 * <li>{@code "Scale"}: multiplies the total, e.g. {@code (0 + Unarmed strength) x @cardMult}.</li>
 * <li>{@code "Cause"}: a {@code DamageCause} asset; causes form a hierarchy.</li>
 * <li>{@code "Types"}: the set of causes one hit counts as, so "slashing and fire" is one event
 *     tagged twice; {@code DamageComposition} decides which member becomes the cause.</li>
 * <li>{@code "Metadata"}: descriptors keyed by ids registered with
 *     {@code DamageMetadataRegistry}.</li>
 * <li>Cause, channel, types and metadata ids resolve at compile; unknown ones are load errors.</li>
 * <li>Reports work on dispatch, not on outcome: a fully blocked hit still counts.</li>
 * </ul>
 */
public final class DealDamage implements IAction
{
    public static final Fields<DealDamage> F = Fields.of(DealDamage.class, DealDamage::create)
        .value("Amount")
        .asset("Cause", Fields.DAMAGE_CAUSE)
        .subject("Target", Subject.Target)
        .value("Scale", 1f)
        .check((r, out) ->
        {
            if (!r.has("Amount") && !Bson.has(r.body(), "Channel"))
                out.error("Amount", "needs an Amount, or a Channel to be worth the striker's strength on");
        });

    private final Value amount;
    private final Value scale;
    private final int cause;
    private final Subject subject;
    /** Shared flyweight; every hit gets a copy. */
    private final DamageComposition types;
    /** Shared flyweights; {@code CastDamage} copies each onto the event. */
    @Nullable
    private final Map<String, IDamageMetadata> metadata;

    public DealDamage(Value amount, @Nullable Value scale, int cause, Subject subject,
                      @Nullable DamageComposition types, @Nullable Map<String, IDamageMetadata> metadata)
    {
        this.amount = amount;
        this.scale = scale;
        this.cause = cause;
        this.subject = subject;
        this.types = types;
        this.metadata = metadata;
    }

    @Nullable
    private static DealDamage create(Fields.Read r)
    {
        BsonDocument config = r.body();
        DamageComposition types = CastDamage.parseTypes(config, "Types", "Channel", r.out());
        if ((Bson.has(config, "Types") || Bson.has(config, "Channel")) && types == null) return null;

        Map<String, IDamageMetadata> metadata = CastDamage.parseMetadata(config, "Metadata", r.out());
        if (Bson.has(config, "Metadata") && metadata == null) return null;

        return new DealDamage(r.value("Amount"), r.value("Scale"), r.asset("Cause"), r.subject("Target"),
            types, metadata);
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        if (target == null) return;

        // The downstream pipeline attaches components, so no buffer means no hit.
        CommandBuffer<EntityStore> commands = ctx.commandBuffer();
        if (commands == null) return;

        // Not gated on a positive base: a channelled hit gets its number from the striker at dispatch.
        float amount = this.amount.get(ctx);
        float scale = this.scale != null ? this.scale.get(ctx) : 1.0f;

        // The striker decides how many events this lands as.
        if (CastDamage.dispatch(ctx, commands, target, this.cause, amount, scale, this.types, this.amount, this.metadata))
            ctx.worked = true;
    }
}
