package me.antir.abilityframework.builtin.ability.data.actions.state;

import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import me.antir.abilityframework.builtin.ability.data.AbilityContext;
import me.antir.abilityframework.builtin.ability.data.actions.IAction;
import me.antir.abilityframework.builtin.ability.data.registry.AbilityVocabulary.AbilityCompile;
import me.antir.abilityframework.builtin.stance.api.StanceApi;
import me.antir.abilityframework.builtin.stance.data.StanceRegistry;
import me.antir.abilityframework.data.asset.Bson;
import org.bson.BsonDocument;
import org.bson.BsonValue;

import javax.annotation.Nullable;
import java.util.logging.Level;

/**
 * Re-points a key for as long as this cast is holding it open.
 *
 * <pre>
 * { "InputOverlay": "Arcane_Rct_Wheel" }
 * { "InputOverlay": { "Remove": true } }
 * </pre>
 *
 * Lays an {@code Ability/Stances} asset's {@code Interactions} table over the caster's current
 * stance, so one button changes meaning while the stance, deck and selection stay.
 *
 * <ul>
 * <li>Not a second parked cast: an entity has one, and a second would end the channel. The
 *     overlay's root is an engine interaction the channel never sees.</li>
 * <li>Put the removal in {@code Finally}. The overlay is transient on the component only as a
 *     backstop for crashes and relogs.</li>
 * <li>Idempotent both ways, so pushing every pulse and removing unconditionally are safe.</li>
 * </ul>
 */
public final class InputOverlay implements IAction
{
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    /** Null for the removal form. */
    @Nullable
    private final String stance;

    public InputOverlay(@Nullable String stance) {
        this.stance = stance;
    }

    // ======================== AUTHORING ========================
    public static void compile(@Nullable BsonValue body, BsonDocument entry, AbilityCompile out)
    {
        BsonDocument config = Bson.asDoc(body);
        if (Bson.bool(config, "Remove", false))
        {
            out.emit(new InputOverlay(null));
            return;
        }

        String stance = Bson.isScalar(body) ? Bson.asString(body) : Bson.str(config, "Stance", "");
        if (stance == null || stance.isEmpty())
        {
            out.error("InputOverlay", "names the Ability/Stances asset whose keys to lay over the"
                + " caster's, or \"Remove\": true to hand them back");
            return;
        }

        // Not resolved here: stance assets may load after abilities. The push reports unknown names.
        out.emit(new InputOverlay(stance));
    }

    // ======================== RUNNING ========================
    @Override
    public void execute(AbilityContext ctx)
    {
        if (ctx.probing) return;

        Ref<EntityStore> caster = ctx.getCasterRef();
        if (caster == null || !caster.isValid()) return;

        CommandBuffer<EntityStore> commandBuffer = ctx.commandBuffer();
        if (commandBuffer == null)
        {
            // No buffer (a teardown from a command or sweep): still clear via the committed store.
            if (this.stance == null) StanceApi.clearOverlay(caster.getStore(), caster);
            return;
        }

        if (this.stance == null)
        {
            StanceApi.clearOverlay(commandBuffer, caster);
            return;
        }

        // Logged: otherwise the key silently keeps its old meaning.
        if (StanceRegistry.of(this.stance) == null)
        {
            LOGGER.at(Level.WARNING).log("no stance named '%s' to overlay", this.stance);
            return;
        }
        StanceApi.setOverlay(commandBuffer, caster, ctx.tick(), this.stance);
    }
}
