package me.antir.abilityframework.builtin.ability.data.actions.resource;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.data.asset.Bson;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Arms a cooldown from inside a program, with no check of its own.
 *
 * <pre>
 * { "TriggerCooldown": 20 }
 * { "TriggerCooldown": { "Duration": 45, "Group": "Domain" } }
 * { "TriggerCooldown": { "Duration": 20, "Gates": [ "arcane.class.domain" ], "Target": "Owner" } }
 * </pre>
 *
 * The same {@link CooldownCost} body a {@code Resources} block compiles, armed immediately (no
 * check, no end-of-cast deferral): for a lockout at a moment of the author's choosing, such as the
 * tick a hit connects, a per-pulse counter, or another entity's row.
 */
public final class TriggerCooldown implements IAction
{
    private final CooldownCost cooldown;

    /**
     * Whose row is armed. {@code Owner} lets a construct's pulse or end handler arm the sorcerer
     * instead of itself (about to despawn).
     */
    private final Subject subject;

    public TriggerCooldown(CooldownCost cooldown, Subject subject)
    {
        this.cooldown = cooldown;
        this.subject = subject;
    }

    /**
     * {@code { "TriggerCooldown": 20 }}. Not recorded as a requirement: prechecking would refuse a
     * cast for the lockout it is about to apply. To be gated too, declare it in {@code Resources}.
     */
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        CooldownCost cooldown = CooldownCost.compile(body, out, false);
        if (cooldown == null) return;

        out.emit(new TriggerCooldown(cooldown,
            Subject.of(Bson.asDoc(body), "Target", out, Subject.Caster)));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        // arm, not pay: pay would defer to the end of the cast.
        if (ctx.probing) return;

        if (this.subject == Subject.Caster)
        {
            this.cooldown.arm(ctx);
            return;
        }

        // An unresolved subject arms nothing rather than falling back to the caster.
        Ref<EntityStore> on = this.subject.resolve(ctx);
        if (on != null) this.cooldown.arm(ctx, on);
    }
}
