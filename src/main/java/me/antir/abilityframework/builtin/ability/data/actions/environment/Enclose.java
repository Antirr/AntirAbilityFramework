package me.antir.abilityframework.builtin.ability.data.actions.environment;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.constructEntities.Area;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.constructEntity.area.AreaCompiler;
import me.antir.abilityframework.builtin.ability.data.constructEntity.area.AreaDefinition;
import me.antir.abilityframework.builtin.ability.data.constructEntity.area.AreaDefs;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Puts an {@link Area} on an entity: an aura with no construct involved.
 *
 * <pre>
 * { "Enclose": { "Shape": "Sphere", "Radius": 6, "Interval": 0.5,
 *                "OnEnter": [ { "Mark": "Chilled" } ],
 *                "OnLeave": [ { "Unmark": "Chilled" } ] } }
 * { "Enclose": { "Radius": 8, "Target": "Target" } }
 * { "Enclose": false }                                     // take the area back off
 * </pre>
 *
 * <ul>
 * <li>The same component a construct carries, on an entity instead, so it moves with them. The
 *     grammar is {@link AreaDefinition}.</li>
 * <li>One area per entity: enclosing again replaces. A second region needs a construct.</li>
 * <li>{@code false} removes it and runs the leave hooks.</li>
 * </ul>
 */
public final class Enclose implements IAction
{
    /** Null when this is a removal. */
    @Nullable
    private final AreaDefinition definition;

    private final Subject subject;

    public Enclose(@Nullable AreaDefinition definition, Subject subject)
    {
        this.definition = definition;
        this.subject = subject;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        if (body != null && body.isBoolean() && !body.asBoolean().getValue())
        {
            out.emit(new Enclose(null, Subject.of(Bson.asDoc(body), "Target", out, Subject.Caster)));
            return;
        }

        BsonDocument config = Bson.asDoc(body);
        if (config == null)
        {
            out.error("Enclose", "is an area — see Shape, Radius, Interval, OnEnter; or false to remove one");
            return;
        }

        // Stable across reloads: the component stores the definition id and a restored aura
        // re-resolves it.
        String name = "Ability/" + out.abilityId() + "/" + out.moveName();

        AreaDefinition definition = AreaCompiler.compile(name, body, out);
        if (definition == null) return;

        AreaDefs.register(definition);
        out.emit(new Enclose(definition, Subject.of(config, "Target", out, Subject.Caster)));
    }

    @Override
    public void execute(AbilityContext ctx)
    {
        if (!(ctx.getStore() instanceof CommandBuffer<EntityStore> commandBuffer)) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        if (target == null || !target.isValid()) return;

        if (this.definition == null)
        {
            // Removal fires no hook the release system watches, so flag the release here.
            Area existing = ctx.getComponent(target, Area.getComponentType());
            if (existing != null) existing.released = true;
            commandBuffer.tryRemoveComponent(target, Area.getComponentType());
            ctx.worked = true;
            return;
        }

        commandBuffer.putComponent(target, Area.getComponentType(), Spawn.area(ctx, this.definition));
        ctx.worked = true;
    }
}
