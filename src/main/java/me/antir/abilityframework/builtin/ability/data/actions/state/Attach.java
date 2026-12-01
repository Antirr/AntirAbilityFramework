package me.antir.abilityframework.builtin.ability.data.actions.state;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.markers.IMarker;
import me.antir.abilityframework.builtin.ability.data.marker.ITimedMarker;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.ability.data.values.Value;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Puts a Java component on somebody, or takes one off.
 *
 * <pre>
 * { "AddComponent": "Infinity" }
 * { "AddComponent": { "Type": "SureHitMarker", "Target": "Target", "Body": { "Radius": 6 } } }
 * { "RemoveComponent": "Infinity" }
 * { "RemoveComponent": { "Type": "SureHitMarker", "Target": "Target", "Mine": true } }
 * </pre>
 *
 * Places a component whose behaviour lives in Java (the counterpart of {@code Mark} for code-backed
 * marks).
 *
 * <ul>
 * <li>{@code Type} resolves only against {@link AbilityVocabulary#component} (markers registered via
 *     {@code AbilityModule.registerMarker} appear under their simple name); unknown names are a load
 *     error listing the valid ones.</li>
 * <li>{@code Body} is decoded once at compile into a prototype cloned per application.</li>
 * <li>{@code Seconds}: a per-cast lifetime for {@link ITimedMarker} components (a body cannot scale).</li>
 * <li>An {@link IMarker} is stamped with the responsible uuid at the put (a dome's hook marks for the
 *     sorcerer).</li>
 * <li>{@code Mine} (removal only): remove only if this caster placed it, e.g. overlapping domes.</li>
 * </ul>
 */
public final class Attach implements IAction
{
    private final AbilityVocabulary.ComponentSpec<?> spec;
    private final Subject subject;
    private final boolean remove;

    private final boolean mine;

    /** Null when no body was authored. */
    @Nullable
    private final Component<EntityStore> prototype;

    /** Null to keep whatever the {@code Body} said. */
    @Nullable
    private final Value seconds;

    private Attach(AbilityVocabulary.ComponentSpec<?> spec, Subject subject, boolean remove, boolean mine,
                   @Nullable Component<EntityStore> prototype, @Nullable Value seconds)
    {
        this.spec = spec;
        this.subject = subject;
        this.remove = remove;
        this.mine = mine;
        this.prototype = prototype;
        this.seconds = seconds;
    }

    /** {@code { "AddComponent": { "Type": "Infinity", "Body": { … } } }}, or the bare name. */
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out) {
        compile(body, out, false);
    }

    /** {@code { "RemoveComponent": "Infinity" }} */
    public static void compileRemove(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out) {
        compile(body, out, true);
    }

    private static void compile(@Nullable BsonValue body, AbilityCompile out, boolean remove)
    {
        BsonDocument config = Bson.asDoc(body);
        String name = Bson.isScalar(body) ? Bson.asString(body) : Bson.str(config, "Type", null);
        if (name == null || name.isEmpty())
        {
            out.error("Type", "names the component to " + (remove ? "remove" : "attach"));
            return;
        }

        AbilityVocabulary.ComponentSpec<?> spec = AbilityVocabulary.component(name);
        if (spec == null)
        {
            out.error("Type", "'" + name + "' is not a component an ability may attach; the ones that"
                + " are: " + String.join(", ", AbilityVocabulary.componentNames()));
            return;
        }

        Component<EntityStore> prototype = null;
        BsonValue authored = Bson.get(config, "Body");
        if (!remove && authored != null && !authored.isNull())
        {
            if (spec.codec() == null)
            {
                out.error("Body", "'" + name + "' has no authored shape, so there is nothing for a Body"
                    + " to say; attach it by name alone");
            }
            else
            {
                prototype = spec.create(authored);
            }
        }

        boolean mine = Bson.bool(config, "Mine", false);
        if (mine && !remove)
        {
            out.error("Mine", "an attach always places its own; Mine is for a removal that must not"
                + " take somebody else's mark off");
        }
        else if (mine && !IMarker.class.isAssignableFrom(spec.type().getTypeClass()))
        {
            out.error("Mine", "'" + name + "' records no owner, so there is nothing to compare against"
                + " — only a marker knows who placed it");
        }

        Value seconds = null;
        if (!remove && Bson.has(config, "Seconds"))
        {
            if (ITimedMarker.class.isAssignableFrom(spec.type().getTypeClass()))
            {
                seconds = out.value(Bson.get(config, "Seconds"), name + ".Seconds", 0.0f);
            }
            else
            {
                out.error("Seconds", "'" + name + "' has no lifetime to set — it lasts until something"
                    + " removes it. Put a duration in its Body if it has one, or use RemoveComponent");
            }
        }

        out.emit(new Attach(spec, Subject.of(config, "Target", out, Subject.Caster), remove,
            mine && remove, prototype, seconds));
    }

    @Override
    @SuppressWarnings("unchecked")
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        CommandBuffer<EntityStore> commands = ctx.commandBuffer();
        if (target == null || commands == null) return;

        ComponentType<EntityStore, Component<EntityStore>> type =
            (ComponentType<EntityStore, Component<EntityStore>>) this.spec.type();

        if (this.remove)
        {
            if (this.mine)
            {
                Component<EntityStore> standing = commands.getComponent(target, type);
                if (!(standing instanceof IMarker marker) || !marker.isFrom(ctx.getResponsibleUuid())) return;
            }

            // tryRemove: the same removal may already be queued this tick, and remove throws.
            commands.tryRemoveComponent(target, type);
            return;
        }

        // put, not add: a CommandBuffer cannot see its own pending attaches, so two adds in one tick
        // crash the flush. Re-applying refreshes.
        Component<EntityStore> component = this.prototype != null
            ? this.prototype.clone() : (Component<EntityStore>) this.spec.factory().get();

        // Before the put, so onAttached can stamp a deadline from it.
        if (this.seconds != null && component instanceof ITimedMarker timed) timed.setSeconds(this.seconds.get(ctx));

        if (component instanceof IMarker marker) marker.setMarkerUuid(ctx.getResponsibleUuid());

        commands.putComponent(target, type, component);
    }
}
