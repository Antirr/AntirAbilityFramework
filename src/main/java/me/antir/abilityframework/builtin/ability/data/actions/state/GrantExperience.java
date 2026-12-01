package me.antir.abilityframework.builtin.ability.data.actions.state;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityKey;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.leveling.LevelingCompiler;
import me.antir.abilityframework.builtin.ability.data.leveling.Progression;
import me.antir.abilityframework.builtin.ability.data.program.Program;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import me.antir.abilityframework.data.Names;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Hands experience to an ability, as an OUTCOME of running some instructions.
 *
 * <pre>
 * { "GrantExperience": { "Amount": 25 } }
 * { "GrantExperience": { "Amount": "10 + 5 * Level", "To": "Limitless" } }
 * { "GrantExperience": { "Amount": 40, "Target": "Target" } }
 * </pre>
 *
 * The imperative counterpart of a {@code Leveling} {@code Experience} tap, for grants that are a
 * consequence of what the ability did (behind an {@code If}, per {@code ForEach} hit, in a
 * {@code Finally}).
 *
 * <ul>
 * <li>{@code To}: receiving ability, default the running one. Unlearned recipients are a no-op.</li>
 * <li>{@code Target}: receiving entity, default the caster.</li>
 * <li>The amount carries the {@code Experience} tag, like a tap's, so one modifier reaches both.</li>
 * </ul>
 */
public final class GrantExperience implements IAction
{
    private final Value amount;
    private final AbilityKey to;
    private final Subject subject;

    public GrantExperience(Value amount, String to, Subject subject)
    {
        this.amount = amount;
        this.to = AbilityKey.of(to);
        this.subject = subject;
    }

    /** {@code { "GrantExperience": { "Amount": 25, "To": "Limitless" } }}. */
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        if (config == null || !Bson.has(config, "Amount"))
        {
            out.error("Amount", "an experience grant states how much");
            return;
        }

        out.emit(new GrantExperience(
            out.value(Bson.get(config, "Amount"), "GrantExperience.Amount", 0.0f, LevelingCompiler.TAG),
            Bson.str(config, "To", ""),
            Subject.of(config, "Target", out, Subject.Caster)));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        if (target == null) return;

        float value = this.amount.get(ctx);
        if (value <= 0.0f) return;

        // The running program's id: the ability for a move, the marker name in a reaction (where an
        // unqualified grant finds no ability and does nothing).
        AbilityKey recipient = this.to;
        if (recipient.isNone())
        {
            Program program = ctx.program();
            recipient = program != null ? program.key() : AbilityKey.NONE;
        }

        Progression.grant(ctx.getStore(), target, ctx.tick(), ctx.tps(), recipient, value, Names.UNKNOWN);
    }
}
