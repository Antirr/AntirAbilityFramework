package me.antir.abilityframework.builtin.ability.data.actions.resource;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.AbilityCooldownsComponent;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.cooldown.CooldownKeys;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.builtin.ability.data.values.Stage;
import me.antir.abilityframework.data.Tags;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.List;

/**
 * A cooldown, as a cost.
 *
 * <pre>
 * "Resources": { "Cooldown": { "Duration": 30, "Pool": 3, "Recover": 8, "Between": 0.5 } }
 * "Resources": { "Cooldown": 6 }                                        // just a Duration
 * "Resources": { "Cooldown": { "Duration": 45, "Gates": [ "arcane.class.domain" ] } }
 * "Resources": { "Cooldown": { "Duration": 20, "Interrupted": 0.25 } }  // a quarter of it if staggered out
 * { "TriggerCooldown": { "Group": "ParryFatigue", "Duration": 0, "Pool": 4, "Recover": 3 } }
 * </pre>
 *
 * <ul>
 * <li>{@code Duration}: runs when the pool empties and refills it whole. With a {@code Recover},
 *     0 means no whole-pool refill (only the trickle); without one, 0 means no cooldown.</li>
 * <li>{@code Pool}: casts in hand at once (default 1, so a plain cooldown empties every cast).</li>
 * <li>{@code Recover}: seconds for one charge to trickle back.</li>
 * <li>{@code Between}: minimum gap between spends.</li>
 * <li>{@code Interrupted}: fraction of {@code Duration} owed when the cast was cut short
 *     (interrupted, unpaid, refused); default 1, 0 spends nothing at all. Release is not cut short.</li>
 * <li>{@code Gates}: a tag-filter row that refuses every ability carrying a matching tag, learned
 *     or not.</li>
 * <li>{@code Group}: a named row that gates only abilities declaring it in {@code Resources} (and
 *     nothing when armed by {@link TriggerCooldown}), for counters read via
 *     {@code Cooldown.Charges.<Name>}. Shares the id space with abilities and moves.</li>
 * <li>{@code Scope}: top-of-file rows are the ability's, move rows the move's; both may apply.</li>
 * </ul>
 *
 * <p>Position decides whether the debt is incurred, but the row is only armed when the cast ends,
 * however it ends. Arming at the position would let a long hold wait out its own cooldown.
 * {@link TriggerCooldown} arms immediately with no check.
 */
public final class CooldownCost implements ICost
{
    private final int keyId;
    private final String describe;
    /** Non-empty for a tag row. */
    private final Tags gates;

    private final Value duration;
    private final Value pool;
    private final Value recover;
    private final Value between;
    private final Value interrupted;

    /**
     * Whether any number reads something that does not bake (a {@link Stage#CAST} term like
     * {@code Grade} or a stat). Baked rows change only with level or overrides, which announce
     * themselves; {@code CooldownShapes} polls only live rows.
     */
    private final boolean live;

    public CooldownCost(int keyId, String keyName, Tags gates, Value duration, Value pool, Value recover,
                        Value between, Value interrupted)
    {
        this.keyId = keyId;
        this.describe = "cooldown " + keyName;
        this.gates = gates != null ? gates : Tags.EMPTY;
        this.duration = duration;
        this.pool = pool;
        this.recover = recover;
        this.between = between;
        this.interrupted = interrupted;
        // Interrupted is resolved at the ending, never installed on the row.
        this.live = !(baked(duration) && baked(pool) && baked(recover) && baked(between));
    }

    private static boolean baked(@Nullable Value value) {
        return value == null || value.isBaked();
    }

    /**
     * Shared by {@code Resources} and {@code TriggerCooldown}. A bare scalar is the {@code Duration}.
     *
     * @param abilityScoped authored at the top of the file (the ability's row) rather than on a move
     */
    public static CooldownCost compile(@Nullable BsonValue body, AbilityCompile out, boolean abilityScoped)
    {
        BsonDocument config = Bson.isScalar(body) ? null : Bson.asDoc(body);

        // Tagged Cooldown, not Cost, so a cost debuff does not lengthen cooldowns.
        Value duration = out.value(Bson.primary(body, "Duration"), "Cooldown.Duration", 0.0f, TAG_COOLDOWN);
        Value pool = out.value(Bson.get(config, "Pool"), "Cooldown.Pool", 1.0f, TAG_COOLDOWN);
        Value recover = out.value(Bson.get(config, "Recover"), "Cooldown.Recover", 0.0f, TAG_COOLDOWN);
        Value between = out.value(Bson.get(config, "Between"), "Cooldown.Between", 0.0f, TAG_COOLDOWN);
        Value interrupted = out.value(Bson.get(config, "Interrupted"), "Cooldown.Interrupted", 1.0f, TAG_COOLDOWN);

        String group = Bson.str(config, "Group", null);
        if (group != null && !group.isEmpty())
            return new CooldownCost(CooldownKeys.resolve(group), group, Tags.EMPTY, duration, pool, recover,
                between, interrupted);

        if (Bson.isLegacyTagMap(config, "Gates"))
        {
            out.error("Gates", "gates are a flat list of dotted paths: [\"arcane.type.technique\"], not {\"Type\": [\"Technique\"]}");
            return null;
        }
        List<String> gates = Bson.tagPaths(config, "Gates");
        if (!gates.isEmpty())
        {
            return new CooldownCost(CooldownKeys.tag(gates), CooldownKeys.spell(gates),
                CooldownKeys.tags(gates), duration, pool, recover, between, interrupted);
        }

        String scope = Bson.str(config, "Scope", "");
        boolean onAbility = "Ability".equalsIgnoreCase(scope)
            || (abilityScoped && !"Move".equalsIgnoreCase(scope));

        String abilityId = out.abilityId();
        String moveName = out.moveName();
        if (onAbility || moveName == null || moveName.isEmpty())
            return new CooldownCost(CooldownKeys.ability(abilityId), abilityId, Tags.EMPTY,
                duration, pool, recover, between, interrupted);

        return new CooldownCost(CooldownKeys.move(abilityId, moveName), abilityId + '/' + moveName,
            Tags.EMPTY, duration, pool, recover, between, interrupted);
    }

    public int keyId() {
        return this.keyId;
    }

    @Override
    public int cooldownKey() {
        return this.keyId;
    }

    public Tags gates() {
        return this.gates;
    }

    // ======================== THE NUMBERS ========================
    // Readable without a cast, for tooltips and pool checks (a Recover shorter than Between means the
    // pool can never drain).
    public Value duration() {
        return this.duration;
    }

    public Value pool() {
        return this.pool;
    }

    public Value recover() {
        return this.recover;
    }

    public Value between() {
        return this.between;
    }

    public boolean live() {
        return this.live;
    }

    @Override
    public boolean check(AbilityContext ctx)
    {
        AbilityCooldownsComponent cooldowns = ctx.cooldowns();
        if (cooldowns != null && !cooldowns.ready(this.keyId, ctx.tick(), ctx.tps())) return false;

        // A row owed by a cast still in flight counts as taken, closing the deferred-arming window.
        if (!ctx.cooldownOwedInFlight(this.keyId)) return true;

        ctx.blocked = this.describe + " (in use)";
        return false;
    }

    /**
     * Records the debt on the cast, to be armed when it ends. An execution with no ending (a marker
     * reaction, a construct's inline list, a state transition) arms immediately.
     */
    @Override
    public void pay(AbilityContext ctx)
    {
        if (ctx.hasEnd()) ctx.cast().oweCooldown(this);
        else arm(ctx);
    }

    @Override
    public boolean paysAtEnd() {
        return true;
    }

    /**
     * Installs the row and spends the charge. Numbers resolve here, at the ending, so a charge-scaled
     * {@code Duration} reads the tier actually reached and {@code Interrupted} knows how it ended.
     */
    public void arm(AbilityContext ctx) {
        arm(ctx, null);
    }

    /**
     * @param subject null for the caster. Set by {@link TriggerCooldown}'s {@code Target}, e.g. so a
     *                dome's end handler (running with the dome as caster) arms the sorcerer.
     */
    public void arm(AbilityContext ctx, @Nullable Ref<EntityStore> subject)
    {
        float duration = this.duration.get(ctx);
        if (cutShort(ctx))
        {
            float owed = this.interrupted.get(ctx);
            // Forgiven: no transaction at all, so no charge is spent and Between does not arm.
            if (owed <= 0.0f) return;
            duration *= owed;
        }

        AbilityCooldownsComponent cooldowns = ctx.ensureComponent(subject == null ? ctx.getCasterRef() : subject,
            AbilityCooldownsComponent.getComponentType(), AbilityCooldownsComponent::new);
        if (cooldowns == null) return;

        cooldowns.spend(this.keyId, Math.max(1, Math.round(this.pool.get(ctx))),
            duration, this.recover.get(ctx), this.between.get(ctx),
            this.gates, ctx.tick(), ctx.tps());
    }

    /** Interrupted, unpaid or refused. A release is how a charge fires, so it is not cut short. */
    private static boolean cutShort(AbilityContext ctx)
    {
        int reason = ctx.endReason;
        return reason == AbilityContext.END_INTERRUPTED
            || reason == AbilityContext.END_UNPAID
            || reason == AbilityContext.END_REFUSED;
    }

    /**
     * Arms everything this cast owes and clears the debt. Called from the single cast-ending path,
     * before the teardown, so a {@code Finally} can adjust the armed row.
     */
    public static void armOwed(AbilityContext ctx)
    {
        List<CooldownCost> owed = ctx.cast().owedCooldowns();
        if (owed == null || owed.isEmpty()) return;

        for (int i = 0; i < owed.size(); i++)
            owed.get(i).arm(ctx);
        ctx.cast().clearOwedCooldowns();
    }

    @Override
    public String describe() {
        return this.describe;
    }
}
