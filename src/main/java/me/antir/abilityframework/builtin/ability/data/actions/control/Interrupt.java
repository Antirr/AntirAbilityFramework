package me.antir.abilityframework.builtin.ability.data.actions.control;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.Tags;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.cast.CastLanes;
import me.antir.abilityframework.builtin.ability.data.cooldown.CooldownKeys;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.systems.AbilitySystems;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Stops whatever somebody is doing.
 *
 * <pre>
 * "Interrupt"                                        // the caster's own cast, every lane
 * { "Interrupt": "Target" }                          // whoever is in scope
 * { "Interrupt": { "Target": "Target", "Force": true } }
 * { "Interrupt": { "Tags": ["arcane.type.combat-card"] } }   // only if it is a swing
 * { "Interrupt": { "Lane": "Mobility" } }                     // only their dash
 * </pre>
 *
 * Ends a parked cast on the named entity (Stop only ends the running one).
 *
 * <ul>
 * <li>The interrupted cast's {@code Finally} still runs, so it cannot strand state.</li>
 * <li>A phase authored {@code "Interruptable": false} refuses unless {@code "Force": true}.</li>
 * <li>{@code Tags} narrows to casts carrying those tags (matched verbatim, not expanded);
 *     {@code Lane} narrows to one {@link CastLanes} lane. Both default to anything.</li>
 * <li>Finding nothing to stop is not an error. Success sets {@code Worked}.</li>
 * </ul>
 */
public final class Interrupt implements IAction
{
    private final Subject subject;
    private final boolean force;

    /** {@code -1} for every lane. */
    private final int lane;

    /** {@link Tags#EMPTY} for anything. */
    private final Tags filter;

    private Interrupt(Subject subject, boolean force, int lane, Tags filter)
    {
        this.subject = subject;
        this.force = force;
        this.lane = lane;
        this.filter = filter;
    }

    /** {@code "Interrupt"}, {@code { "Interrupt": "Target" }}, or the object form. */
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        // The bare string form names the subject.
        BsonDocument config = Bson.asDoc(body);
        Subject subject = Subject.of(Bson.isScalar(body) ? new BsonDocument("Target", body) : config,
            "Target", out, Subject.Caster);

        // Verbatim, not expanded, so a parent tag does not widen the filter to its children.
        Tags filter = CooldownKeys.tags(Bson.tagPaths(config, "Tags"));

        // An unknown lane is an error rather than a silent "all".
        int lane = -1;
        if (Bson.has(config, "Lane"))
        {
            String authored = Bson.str(config, "Lane", "");
            lane = CastLanes.of(authored);
            if (lane < 0) out.error("Lane", Bson.badWord(authored, "cast lane", CastLanes.ACCEPTED));
        }

        out.emit(new Interrupt(subject, Bson.bool(config, "Force", false), lane, filter));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        CommandBuffer<EntityStore> commands = ctx.commandBuffer();
        if (target == null || commands == null) return;

        if (AbilitySystems.interrupt(commands, target, this.lane, this.filter, this.force)) ctx.worked = true;
    }
}
