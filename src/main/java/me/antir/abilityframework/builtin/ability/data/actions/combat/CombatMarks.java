package me.antir.abilityframework.builtin.ability.data.actions.combat;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.markers.IMarker;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.data.asset.Bson;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.function.Supplier;

/** The raise/end scaffolding {@link Guard}, {@link Parry} and {@link Perilous} share. */
final class CombatMarks
{
    private CombatMarks() {}

    /** The {@code Target} of an {@code EndX} body: {@code true}, or {@code { "Target": "Target" }}. */
    static Subject endSubject(@Nullable BsonValue body, AbilityCompile out)
    {
        return Subject.of(Bson.isScalar(body) ? null : Bson.asDoc(body), "Target", out, Subject.Caster);
    }

    /**
     * Removes the marker when {@code end}, else puts the one {@code raise} builds (null raises
     * nothing), owned by the responsible id so a construct's mark belongs to its owner.
     */
    static <T extends IMarker> void apply(AbilityContext ctx, Subject subject,
                                          Supplier<ComponentType<EntityStore, T>> typeOf,
                                          boolean end, Supplier<T> raise)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = subject.resolve(ctx);
        CommandBuffer<EntityStore> commands = ctx.commandBuffer();
        if (target == null || commands == null) return;

        ComponentType<EntityStore, T> type = typeOf.get();
        if (end)
        {
            // tryRemove: a teardown can be reached twice in one tick (an interrupt whose Finally
            // interrupts back), and remove throws on the second.
            commands.tryRemoveComponent(target, type);
            return;
        }

        T mark = raise.get();
        if (mark == null) return;
        mark.setMarkerUuid(ctx.getResponsibleUuid());

        // put, not add: a CommandBuffer cannot see its own pending attaches, so two adds in one tick
        // crash the flush. Re-raising refreshes.
        commands.putComponent(target, type, mark);
        ctx.worked = true;
    }
}
