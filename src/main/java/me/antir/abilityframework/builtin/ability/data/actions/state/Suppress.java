package me.antir.abilityframework.builtin.ability.data.actions.state;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.components.markers.MarkerSuppression;
import me.antir.abilityframework.builtin.ability.data.marker.MarkerDefs;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.query.Subject;
import me.antir.abilityframework.data.asset.Bson;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;

/**
 * Vetoes a mark, or lifts that veto.
 *
 * <pre>
 * { "Suppress":   { "Marker": "SureHitMarker", "By": "SimpleDomain" } }
 * { "Unsuppress": { "Marker": "SureHitMarker", "By": "SimpleDomain" } }
 * </pre>
 *
 * A ward: "while I am up, that mark does not count", without removing it (Simple Domain vs a
 * domain's designation).
 *
 * <ul>
 * <li>{@code Marker}: a component or authored marker name (checked against both).</li>
 * <li>{@code By}: the source key the lift matches on; defaults to the ability id. Wards never lift
 *     each other's vetoes. Re-raising is idempotent, so pulse-safe.</li>
 * <li>Session-local; the component is removed when its last veto is. See {@link MarkerSuppression}.</li>
 * </ul>
 */
public final class Suppress implements IAction
{
    private final String marker;
    private final String source;
    private final Subject subject;
    private final boolean lift;

    private Suppress(String marker, String source, Subject subject, boolean lift)
    {
        this.marker = marker;
        this.source = source;
        this.subject = subject;
        this.lift = lift;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out) {
        compile(body, out, false);
    }

    public static void compileLift(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out) {
        compile(body, out, true);
    }

    private static void compile(@Nullable BsonValue body, AbilityCompile out, boolean lift)
    {
        BsonDocument config = Bson.asDoc(body);

        String marker = Bson.isScalar(body) ? Bson.asString(body) : Bson.str(config, "Marker", null);
        if (marker == null || marker.isEmpty())
        {
            out.error("Marker", "names the mark to " + (lift ? "stop vetoing" : "veto"));
            return;
        }

        // Both marker vocabularies: attachable components and authored marker files.
        if (AbilityVocabulary.component(marker) == null && !MarkerDefs.names().contains(marker))
        {
            out.error("Marker", "'" + marker + "' is neither a component an ability may attach nor an"
                + " authored marker; attachable: " + String.join(", ", AbilityVocabulary.componentNames()));
            return;
        }

        String source = Bson.str(config, "By", out.abilityId());
        if (source == null || source.isEmpty())
        {
            out.error("By", "a veto names the source holding it, so the lift can match on it");
            return;
        }

        out.emit(new Suppress(marker, source, Subject.of(config, "Target", out, Subject.Caster), lift));
    }

    // ======================== RUNTIME ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> target = this.subject.resolve(ctx);
        CommandBuffer<EntityStore> commands = ctx.commandBuffer();
        if (target == null || commands == null) return;

        MarkerSuppression suppression = commands.getComponent(target, MarkerSuppression.getComponentType());

        if (this.lift)
        {
            if (suppression == null) return;
            suppression.release(this.marker, this.source);

            // Removed with the last veto so presence stays an archetype check. tryRemove: another
            // lift may have queued the same removal this tick.
            if (suppression.isEmpty())
                commands.tryRemoveComponent(target, MarkerSuppression.getComponentType());
            return;
        }

        if (suppression != null)
        {
            suppression.suppress(this.marker, this.source);
            return;
        }

        // put, not ensureAndGetComponent: a CommandBuffer cannot see its own pending attaches.
        MarkerSuppression fresh = new MarkerSuppression();
        fresh.suppress(this.marker, this.source);
        commands.putComponent(target, MarkerSuppression.getComponentType(), fresh);
    }
}
